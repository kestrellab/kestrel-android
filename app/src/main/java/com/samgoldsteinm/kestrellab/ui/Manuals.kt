package com.samgoldsteinm.kestrellab.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Manual
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.library.ScreenScraper
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// ---- A manual's pages ------------------------------------------------------------------------------------------------

private interface Book : Closeable {
    val pages: Int
    /** A page, about this many pixels on its longer side. */
    fun page(index: Int, longest: Int): Bitmap
}

private class PdfBook(file: ParcelFileDescriptor) : Book {
    private val pdf = try { PdfRenderer(file) } catch (error: Exception) { file.close(); throw error }
    override val pages = pdf.pageCount
    override fun page(index: Int, longest: Int): Bitmap = pdf.openPage(index).use { page ->
        val scale = longest.toFloat() / max(page.width, page.height).coerceAtLeast(1)
        val picture = Bitmap.createBitmap(max(1, (page.width * scale).toInt()), max(1, (page.height * scale).toInt()), Bitmap.Config.ARGB_8888)
        picture.eraseColor(android.graphics.Color.WHITE)
        page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        picture
    }
    override fun close() = pdf.close()
}

private fun picture(source: ImageDecoder.Source, longest: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
    val longer = max(info.size.width, info.size.height)
    if (longer > longest) decoder.setTargetSize(max(1, info.size.width * longest / longer), max(1, info.size.height * longest / longer))
}

/** Scanned pages in a zip, in the order their names count. */
private class ComicBook(file: File) : Book {
    private val zip = ZipFile(file)
    private val names = zip.entries().asSequence().filter { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in Manuals.PICTURES && "__MACOSX" !in it.name }
        .sortedBy { entry -> entry.name.lowercase().replace(Regex("\\d+")) { it.value.padStart(9, '0') } }.toList()
    override val pages = names.size
    override fun page(index: Int, longest: Int) = picture(ImageDecoder.createSource(ByteBuffer.wrap(zip.getInputStream(names[index]).use { it.readBytes() })), longest)
    override fun close() = zip.close()
}

private class OnePicture(private val uri: Uri) : Book {
    override val pages = 1
    override fun page(index: Int, longest: Int) = picture(ImageDecoder.createSource(KestrelApp.context.contentResolver, uri), longest)
    override fun close() = Unit
}

/** An open manual. One page is drawn at a time, away from the main thread, and the last few are kept. */
private class Reading(private val manual: Manual) {
    var book by mutableStateOf<Book?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private val lock = Mutex()
    private var closed = false
    private val kept = LruCache<Int, ImageBitmap>(5)
    private val copy = File(KestrelApp.context.cacheDir, "manual-open")

    fun open() {
        KestrelApp.scope.launch {
            lock.withLock {
                if (closed) return@withLock
                val opened = withContext(Dispatchers.IO) { runCatching { read() }.getOrNull()?.let { if (it.pages > 0) it else { it.close(); null } } }
                book = opened
                failed = opened == null
            }
        }
    }

    private fun read(): Book {
        val uri = Uri.parse(manual.uri)
        val resolver = KestrelApp.context.contentResolver
        fun here(): File = if (uri.scheme == "file") File(uri.path!!) else copy.also { to -> resolver.openInputStream(uri)!!.use { from -> to.outputStream().use(from::copyTo) } }
        return when (manual.extension) {
            // Straight from where it is; through a copy when that place can't jump about in a file.
            "pdf" -> runCatching { PdfBook(resolver.openFileDescriptor(uri, "r")!!) }
                .getOrElse { PdfBook(ParcelFileDescriptor.open(here(), ParcelFileDescriptor.MODE_READ_ONLY)) }
            "cbz" -> ComicBook(here())
            else -> OnePicture(uri)
        }
    }

    fun ready(index: Int): ImageBitmap? = kept.get(index)

    suspend fun page(index: Int, longest: Int): ImageBitmap? = kept.get(index) ?: lock.withLock {
        val from = book
        if (closed || from == null) return@withLock null
        kept.get(index) ?: withContext(Dispatchers.IO) {
            runCatching { from.page(index, longest).let { it.copy(Bitmap.Config.HARDWARE, false) ?: it }.asImageBitmap() }.getOrNull()
        }?.also { kept.put(index, it) }
    }

    fun close() {
        closed = true
        KestrelApp.scope.launch { lock.withLock { withContext(Dispatchers.IO) { runCatching { book?.close() }; copy.delete() } } }
    }
}

// ---- The reader ------------------------------------------------------------------------------------------------------

/** For the self-test: the open manual's page and how many there are. */
object ManualPlace {
    var page = -1
    var pages = 0
}

/** A manual over the whole screen. It opens at the page it was left at, over the library or a paused game. */
@Composable
fun ManualReader(game: Game, manual: Manual, close: () -> Unit) {
    val reading = remember(manual.uri) { Reading(manual) }
    DisposableEffect(reading) {
        reading.open()
        onDispose { reading.close(); ManualPlace.page = -1 }
    }
    BackHandler(onBack = close)
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}) {
        val book = reading.book
        if (book != null) Pages(game, reading, book, focus, close)
        else Column(Modifier.fillMaxSize().windowInsetsPadding(barInsets())) {
            ReaderBar(game, "", close)
            Box(Modifier.fillMaxSize().focusRequester(focus).focusable(), Alignment.Center) {
                if (reading.failed) Column(Modifier.padding(24.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    Txt("This manual couldn't be opened.", 18f, weight = 800)
                    Txt(manual.name, 13f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                } else CircularProgressIndicator(Modifier.size(28.dp), color = colours.v, strokeWidth = 3.dp)
            }
        }
    }
    LaunchedEffect(reading.book) { runCatching { focus.requestFocus() } }
}

@Composable
private fun ReaderBar(game: Game, detail: String, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(game.title, 16f, weight = 800, lines = 1)
            if (detail.isNotEmpty()) Txt(detail, 12f, weight = 600, colour = Wafer.copy(alpha = 0.65f), lines = 1)
        }
        if (App.controller) Txt("L / R turn pages · X zooms · B closes", 12f, weight = 600, colour = Wafer.copy(alpha = 0.6f), lines = 1)
        // A controller closes it with B, so its d-pad stays with the pages.
        Box(Modifier.tap(19.dp, reachable = false, action = close).raised(19.dp, 8.dp).padding(horizontal = 18.dp, vertical = 9.dp)) { Txt("Done", 14f, weight = 800) }
    }
}

@Composable
private fun Pages(game: Game, reading: Reading, book: Book, focus: FocusRequester, close: () -> Unit) {
    val state = rememberPagerState(Manuals.page(game).coerceIn(0, book.pages - 1)) { book.pages }
    val scope = rememberCoroutineScope()
    var scale by remember { mutableFloatStateOf(1f) }
    var place by remember { mutableStateOf(Offset.Zero) }
    var room by remember { mutableStateOf(Size.Zero) }
    fun within(at: Offset) = Offset(at.x.coerceIn(-(scale - 1) * room.width / 2, (scale - 1) * room.width / 2),
        at.y.coerceIn(-(scale - 1) * room.height / 2, (scale - 1) * room.height / 2))
    /** Larger or smaller with this point staying where it is. */
    fun zoom(to: Float, around: Offset) {
        val by = to.coerceIn(1f, 4f) / scale
        val from = around - Offset(room.width / 2, room.height / 2)
        scale *= by
        place = within((place - from) * by + from)
    }
    fun middle() = Offset(room.width / 2, room.height / 2)
    fun turn(by: Int) {
        val to = (state.targetPage + by).coerceIn(0, book.pages - 1)
        if (to != state.targetPage) scope.launch { if (Motion.still) state.scrollToPage(to) else state.animateScrollToPage(to) }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.settledPage }.collect {
            scale = 1f
            place = Offset.Zero
            Manuals.left(game, it)
            ManualPlace.page = it
            ManualPlace.pages = book.pages
        }
    }
    PadKeys { key ->
        when (key) {
            PadKey.Left -> turn(-1)
            PadKey.Right -> turn(1)
            PadKey.Secondary -> zoom(if (scale < 1.5f) 1.8f else if (scale < 2.4f) 2.8f else 1f, middle())
            PadKey.Menu -> close()
            else -> Unit
        }
        true
    }
    Column(Modifier.fillMaxSize().windowInsetsPadding(barInsets()).focusRequester(focus).onPreviewKeyEvent { event ->
        val way = when (event.key) {
            Key.DirectionLeft -> Offset(1f, 0f)
            Key.DirectionRight -> Offset(-1f, 0f)
            Key.DirectionUp -> Offset(0f, 1f)
            Key.DirectionDown -> Offset(0f, -1f)
            Key.PageUp -> { if (event.type == KeyEventType.KeyDown) turn(-1); return@onPreviewKeyEvent true }
            Key.PageDown -> { if (event.type == KeyEventType.KeyDown) turn(1); return@onPreviewKeyEvent true }
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown) {
            if (scale > 1.01f) place = within(place + Offset(way.x * room.width, way.y * room.height) * 0.12f)
            else if (way.x != 0f) turn(-way.x.toInt())
            else if (way.y > 0) zoom(1.8f, middle())
        }
        true
    }.focusable()) {
        ReaderBar(game, "Page ${state.currentPage + 1} of ${book.pages}", close)
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1.01f) { scale = 1f; place = Offset.Zero } else zoom(2.2f, it) }) }
            .pointerInput(Unit) {
                // Two fingers zoom; one moves a page that is larger than the screen, and otherwise turns it.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var moved = Offset.Zero
                    var ours = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val down = event.changes.count { it.pressed }
                        if (down == 0) break
                        val pan = event.calculatePan()
                        moved += pan
                        if (down > 1 || scale > 1.01f && moved.getDistance() > viewConfiguration.touchSlop) ours = true
                        if (!ours) continue
                        if (down > 1) event.calculateCentroid().let { if (it != Offset.Unspecified) zoom(scale * event.calculateZoom(), it) }
                        place = within(place + pan)
                        event.changes.forEach { it.consume() }
                    }
                }
            }) {
            room = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val longest = (max(constraints.maxWidth, constraints.maxHeight) * 1.6f).toInt().coerceIn(1200, 3000)
            HorizontalPager(state, Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = place.x; translationY = place.y },
                beyondViewportPageCount = 1, pageSpacing = 16.dp, userScrollEnabled = scale <= 1.01f) { index ->
                var image by remember { mutableStateOf(reading.ready(index)) }
                var tried by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { if (image == null) { image = reading.page(index, longest); tried = true } }
                Box(Modifier.fillMaxSize(), Alignment.Center) {
                    image?.let { Image(it, "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium) }
                        ?: if (tried) Txt("This page couldn't be drawn.", 15f, weight = 600) else CircularProgressIndicator(Modifier.size(28.dp), color = colours.v, strokeWidth = 3.dp)
                }
            }
        }
    }
}

// ---- A game's manual -------------------------------------------------------------------------------------------------

private val KINDS = arrayOf("application/pdf", "application/vnd.comicbook+zip", "application/x-cbz", "image/*", "application/octet-stream", "application/zip")

/** Which manual a game has, and every way to get one. */
@Composable
fun ManualScreen(id: String) {
    val game = Library.game(id) ?: return
    val manual = Manuals.of(game)
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { Manuals.add(listOf(it), game) } }
    var removing by remember { mutableStateOf<Manual?>(null) }
    val others by produceState(emptyList<Manual>(), Manuals.files, id) { value = withContext(Dispatchers.Default) { Manuals.suggestions(game) } }
    val searching = Manuals.searching(id)
    SettingsPage("Manual") {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            GameArt(game, Modifier.size(66.dp, 88.dp).clip(RoundedCornerShape(10.dp)), star = false)
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Txt(game.title, 18f, weight = 800, lines = 2)
                Txt(game.system.label, 13f, weight = 600, colour = colours.v)
            }
        }
        if (manual != null) Card("Its manual") {
            LinkRow("Read it", manual.name) { App.reading = game }
            if (Manuals.chosen(game)) LinkRow("Match by name instead", "Use the manual whose file is called like the game") { Manuals.forget(game) }
            if (manual.uri.startsWith("file:")) LinkRow("Delete it", "Only Kestrel Lab's copy") { removing = manual }
        }
        Card(if (manual == null) "Get one" else "Get another", if (ScreenScraper.ready) "Looking online sends ScreenScraper.fr the game's console, file name, size and checksum, and nothing else."
            else "This copy of Kestrel Lab was built without ScreenScraper's login, so it can't look online.") {
            if (ScreenScraper.ready) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    LinkRow(if (searching) "Looking for its manual…" else "Find it online", "From ScreenScraper.fr") {
                        if (!searching) scope.launch { App.notice = Manuals.find(game) ?: "Found a manual." }
                    }
                }
                if (searching) CircularProgressIndicator(Modifier.size(20.dp), color = colours.v, strokeWidth = 2.5.dp)
            }
            LinkRow("Choose a file", "A PDF, a CBZ of scanned pages, or a picture") {
                runCatching { pick.launch(KINDS) }.onFailure { App.notice = "This device has no file picker." }
            }
        }
        val rest = others.filter { it.uri != manual?.uri }
        if (rest.isNotEmpty()) Card("Manuals you have", "The likeliest first." + if (rest.size > 60) " The first 60 of ${rest.size}." else "") {
            rest.take(60).forEach { other -> LinkRow(other.name, if (other.uri.startsWith("file:")) "" else "In your games folder") { Manuals.choose(game, other); App.notice = "That's its manual now." } }
        }
    }
    removing?.let { gone -> Ask("Delete this manual?", "${gone.name} is deleted from Kestrel Lab. The file you added it from stays where it is.", "Delete", { removing = null }) { Manuals.remove(gone) } }
}

// ---- Settings --------------------------------------------------------------------------------------------------------

@Composable
fun ManualsScreen() {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) Manuals.add(it) }
    val batch = Manuals.Batch
    var removing by remember { mutableStateOf(false) }
    val matched by produceState<Int?>(null, Manuals.files, Library.games) { value = withContext(Dispatchers.Default) { Library.games.count { Manuals.of(it) != null } } }
    val missing by produceState(emptyList<Game>(), Manuals.files, Library.games, batch.running) { value = withContext(Dispatchers.Default) { Manuals.missing() } }
    var without by remember { mutableStateOf(emptySet<GameSystem>()) }
    SettingsPage("Manuals") {
        Card("Your manuals", "PDFs, CBZ files of scanned pages, and pictures called “manual” in your games folders are found by themselves. Each goes with the game it is named after: " +
            "“Star Kestrel (USA).pdf” goes with Star Kestrel. Open one from the game's page, or from the menu while playing.") {
            Txt("${matched ?: "…"} of ${Library.games.size} games have a manual", 15f, weight = 600, modifier = Modifier.padding(vertical = 8.dp))
            LinkRow("Add manuals", "Copied into Kestrel Lab") { runCatching { pick.launch(KINDS) }.onFailure { App.notice = "This device has no file picker." } }
        }
        if (!ScreenScraper.ready) Card("Finding manuals online") {
            Txt("This copy of Kestrel Lab was built without ScreenScraper's login, so it can't look online. Your own manuals work.", 14f, weight = 500, modifier = Modifier.padding(vertical = 8.dp))
        } else {
            Card("Find missing manuals", "From ScreenScraper.fr, within what it allows in a day. A manual is usually 2 to 20 MB. Games it has none for aren't asked about again for 30 days. " +
                "It stops when Kestrel Lab leaves the screen, and carries on when started again.") {
                if (batch.running) {
                    Column(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator({ batch.done.toFloat() / batch.total.coerceAtLeast(1) }, Modifier.fillMaxWidth(), color = colours.v, trackColor = Color.White.copy(alpha = 0.15f))
                        Txt("${batch.done} of ${batch.total}, ${batch.found} found", 15f, weight = 700)
                    }
                    LinkRow("Stop") { batch.stop() }
                } else {
                    batch.report?.let { Txt(it, 14f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 6.dp)) }
                    missing.groupBy { it.system }.toSortedMap().forEach { (system, games) ->
                        SwitchRow(system.label, if (games.size == 1) "1 game" else "${games.size} games", system !in without) { without = if (it) without - system else without + system }
                    }
                    val wanted = missing.filter { it.system !in without }
                    if (wanted.isNotEmpty()) LinkRow("Look up ${wanted.size} ${if (wanted.size == 1) "game" else "games"}") { batch.start(wanted) }
                    else if (missing.isEmpty()) Txt("Every game it could have a manual for has one, or was looked up in the last 30 days.", 14f, weight = 500, modifier = Modifier.padding(vertical = 6.dp))
                }
                SwitchRow("Find new games' manuals", "One at a time when games are added, never while you play.", Prefs.autoManuals) { Prefs.autoManuals = it }
                SwitchRow("Use mobile data", "Otherwise only on Wi-Fi.", Prefs.manualsOnMobile) { Prefs.manualsOnMobile = it }
                val bytes = Manuals.downloadedBytes
                if (bytes > 0 && !batch.running) LinkRow("Remove downloaded manuals", "They take ${Formatter.formatShortFileSize(context, bytes)}. Your own stay.") { removing = true }
            }
            Account()
        }
    }
    if (removing) Ask("Remove downloaded manuals?", "The manuals from ScreenScraper are deleted from this device. They can be found again. Your own stay.", "Remove", { removing = false }) { Manuals.removeDownloaded() }
}

@Composable
private fun Account() {
    var saved by remember { mutableStateOf(ScreenScraper.account) }
    var user by remember { mutableStateOf(saved?.user.orEmpty()) }
    var password by remember { mutableStateOf("") }
    val style = TextStyle(fontFamily = Rounded, fontSize = 16.sp)
    Card("Your ScreenScraper account", "Not needed. A free account from screenscraper.fr gives you a daily allowance of your own, so searches go on when the shared one is used up. It is kept locked on this device, and sent only to ScreenScraper.") {
        val now = saved
        if (now != null) {
            Txt("Signed in as ${now.user}", 15f, weight = 600, modifier = Modifier.padding(vertical = 8.dp))
            LinkRow("Remove the login") { ScreenScraper.account = null; saved = null; user = "" }
        } else Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Txt("User name", 13f, weight = 500) }, singleLine = true, textStyle = style,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Txt("Password", 13f, weight = 500) }, singleLine = true, textStyle = style,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (user.isNotBlank() && password.isNotEmpty()) Pill("Save") {
                runCatching { ScreenScraper.account = ScreenScraper.Login(user.trim(), password) }
                    .onSuccess { saved = ScreenScraper.account; password = "" }.onFailure { App.notice = "This device couldn't lock the login away, so it wasn't kept." }
            }
        }
    }
}

/** Opens a game's manual, or the page for getting one. */
fun openManual(game: Game) { if (Manuals.of(game) != null) App.reading = game else App.open(Page.Manual(game.id)) }
