package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.library.ConsoleSaves
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SaveImport
import com.samgoldsteinm.kestrellab.library.SaveExport
import com.samgoldsteinm.kestrellab.emulation.TexturePacks

import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.CoverStyle
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Share
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.FilterNone
import androidx.compose.material.icons.outlined.CropLandscape
import androidx.compose.material.icons.outlined.CropPortrait
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.outlined.PhoneIphone
import com.samgoldsteinm.kestrellab.sync.Share
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import com.samgoldsteinm.kestrellab.library.Collections
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.OnlinePlay
import com.samgoldsteinm.kestrellab.emulation.SaveState
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Manuals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A game's own page: its cover, its facts, its saves, and everything that can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GamePage(id: String) {
    val game = Library.game(id) ?: return
    val saves = rememberSaves(game)
    val start = remember { FocusRequester() }
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val field = Art.field(game)
    val p = colours

    Canvas(Modifier.fillMaxSize()) {
        drawRect(p.graphite)
        field?.let { drawPicture(it, fill = true, alpha = 0.6f) }
        drawRect(Brush.verticalGradient(listOf(p.violet.copy(alpha = 0.25f), p.graphite.copy(alpha = 0.8f), p.graphite)))
    }
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(barInsets())) {
        val wide = maxWidth > 620.dp
        val short = maxHeight < 520.dp
        val tall = maxHeight
        val across = maxWidth
        // The space takes the art's own shape: a box that lies flat gets a flat space, an upright one an upright one.
        val lead = Art.leading(game.id)
        LaunchedEffect(game.id, Prefs.coverStyle) { Prefs.coverStyle.kind?.let { Art.fetch(game, it) } }
        val aspect = Art.cover(game, 900, lead)?.let { (it.width.toFloat() / it.height).coerceIn(0.5f, 2.2f) } ?: game.system.boxAspect
        val context = LocalContext.current

        @Composable
        fun art(width: Dp, modifier: Modifier = Modifier) = Box {
            val shape = RoundedCornerShape(16.dp)
            GameArt(game, modifier.width(width).aspectRatio(aspect).glow(p.violet.copy(alpha = 0.45f), 16.dp, 30.dp, 12.dp)
                .glow(Color.Black.copy(alpha = 0.55f), 16.dp, 20.dp, 12.dp)
                .clip(shape).drawWithContent {
                    drawContent()
                    drawRect(Brush.linearGradient(0f to Color.White.copy(alpha = 0.18f), 0.45f to Color.Transparent))
                }.border(1.dp, edge(0.5f, 0.1f), shape), 900, star = false, kind = lead)
            if (Art.searching(game.id)) Row(Modifier.padding(10.dp).glass(15.dp, 0.6f, lifted = false).padding(horizontal = 12.dp, vertical = 8.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = p.v, strokeWidth = 2.dp)
                Txt("Looking for its cover…", 12f, lines = 1)
            }
        }

        @Composable
        fun details(modifier: Modifier) = Column(modifier, Arrangement.spacedBy(if (short) 10.dp else 14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // Its console, pressed to choose another.
                Row(Modifier.tap(13.dp) { LibraryDialogs.picking = game.id }.raised(13.dp, 6.dp).padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                    Txt(game.system.label.uppercase(), 11f, weight = 800, spacing = 1.2f, lines = 1)
                    Icon(Icons.Rounded.KeyboardArrowDown, "Change system", Modifier.size(16.dp), Color.White)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Txt(game.title, if (wide && !short) 30f else 26f, Modifier.weight(1f, fill = false), weight = 800, lines = 3, shadow = true)
                    GlassButton(Icons.Outlined.Edit, "Rename", size = 34.dp) { renaming = true }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (game.system.experimental) Fact(Icons.Outlined.AutoAwesome, com.samgoldsteinm.kestrellab.emulation.Experimental.LABEL)
                Fact(Icons.Outlined.Schedule, game.lastPlayedAt?.let { "Played ${ago(it).lowercase()}" } ?: "Not played yet")
                if (game.totalSeconds >= 60) Fact(Icons.Outlined.HourglassEmpty, (game.totalSeconds / 60).let { if (it >= 60) "${it / 60}h ${it % 60}m played" else "${it}m played" })
                Fact(Icons.Outlined.Save, when (saves.size) { 0 -> "No saves"; 1 -> "1 save"; else -> "${saves.size} saves" })
                Fact(Icons.Outlined.Storage, Formatter.formatShortFileSize(context, game.size))
                if (game.addedAt > 0) Fact(Icons.Outlined.CalendarToday, "Added " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(game.addedAt))
                game.year?.let { Fact(Icons.Outlined.Event, "Released $it") }
                game.genre?.let { Fact(Icons.Outlined.Category, it) }
                game.players?.let { Fact(Icons.Outlined.Person, playersLine(it)) }
                game.region?.let { Fact(Icons.Outlined.Public, it) }
                val none = game.year == null && game.genre == null && game.players == null
                FactButton(if (none) Icons.Outlined.Add else Icons.Outlined.Edit, if (none) "Add details" else "Edit details") { LibraryDialogs.details = game.id }
            }
            LooksLikeCard(game)
            // An experimental console whose emulator isn't here says so before Play, as Play would.
            if (game.system.experimental) {
                val why by produceState<String?>(null, game.system) { value = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.Experimental.unavailable(game.system) } }
                why?.let { Txt(it, 13f, weight = 600, colour = Color.White.copy(alpha = 0.8f)) }
            }
            FreezeHint(game)
            SystemFileNotice(game)
            val left = saves.firstOrNull { it.automatic }
            Row(Modifier.fillMaxWidth().focusRequester(start).tap(18.dp, lift = 1.02f) { Session.play(game) }.raised(18.dp, 16.dp).height(if (short) 48.dp else 56.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(26.dp), Color.White)
                Txt(if (left != null) "Continue" else "Play", 18f, weight = 800, lines = 1)
            }
            if (left != null) QuietButton("Start again", Modifier.fillMaxWidth()) { Session.play(game, fresh = true) }
            val saveFiles = if (SaveImport.takes(game.system)) rememberSaveFileImport(game) else null
            if (saves.isNotEmpty() || game.system.states || saveFiles != null) SavesSection(game, saves, saveFiles)
            if (SaveExport.offers(game.system)) GlassTile(Icons.Outlined.FileUpload, "Export saves", Modifier.fillMaxWidth(),
                "In-game saves and memory cards, for other emulators") { App.open(Page.SaveExport(game.id)) }
            if (TexturePacks.supports(game.system)) TexturePackCard(game)
            HowItRunsCard(game)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ArtworkTile(game)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassTile(if (game.favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, "Favorite", Modifier.weight(1f),
                        if (game.favorite) "Yes" else "No", if (game.favorite) p.v else Color.White) { Library.toggleFavorite(game.id) }
                    GlassTile(Icons.Outlined.DeleteOutline, "Remove", Modifier.weight(1f), if (game.isCopy) "Deletes its file" else "The file stays", p.rose) { removing = true }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val manual = Manuals.of(game)
                    val looking = Manuals.searching(game.id)
                    if (manual != null) GlassTile(Icons.AutoMirrored.Outlined.MenuBook, "Read the manual", Modifier.weight(1f)) { App.reading = game }
                    GlassTile(Icons.Outlined.ImageSearch, if (manual == null) "Manual" else "Change manual", Modifier.weight(1f),
                        if (looking) "Looking for it…" else if (manual == null) "Find it online or choose a file" else "") { App.open(Page.Manual(game.id)) }
                }
                CollectionsTile(game)
                GlassTile(Icons.Outlined.Tune, "Game settings", Modifier.fillMaxWidth(), "Picture, sound, language and buttons, for this game") { App.open(Page.GameSettings(game.id)) }
                ControlsTile(game)
                AchievementsTile(game)
                if (cheatsOffered(game.system)) GlassTile(CheatsIcon, "Cheats", Modifier.fillMaxWidth(),
                    remember(game.id, com.samgoldsteinm.kestrellab.emulation.Cheats.changed) { cheatsSummary(game.id) }) { App.open(Page.Cheats(game.id)) }
                if (com.samgoldsteinm.kestrellab.library.AddOns.supports(game.system))
                    GlassTile(Icons.Outlined.Extension, "Updates and DLC", Modifier.fillMaxWidth(), addOnsSummary(game)) { App.open(Page.AddOns(game.id)) }
                if (game.system == GameSystem.Vita && game.extension == "vpk") VitaLicenseTile(game)
                if (ConsoleSaves.suits(game.system)) ConsoleSavesTiles(game)
                if (com.samgoldsteinm.kestrellab.library.HomeShortcuts.canPin(com.samgoldsteinm.kestrellab.KestrelApp.context))
                    GlassTile(Icons.Outlined.AddToHomeScreen, "Add to Home Screen", Modifier.fillMaxWidth(), "Start this game from a shortcut with its cover") {
                        com.samgoldsteinm.kestrellab.library.HomeShortcuts.pin(com.samgoldsteinm.kestrellab.KestrelApp.context, game)
                    }
                if (game.system in OnlinePlay.systems) GlassTile(Icons.Outlined.Groups, "Play online", Modifier.fillMaxWidth(), "With friends, by room code") { App.open(Page.Online(game.id)) }
                if (Share.on && !game.inParts) (game.id in Share.sending).let { sent ->
                    GlassTile(Icons.Outlined.PhoneIphone, "Send to iPhone", Modifier.fillMaxWidth(),
                        if (sent) "Shared: it arrives the next time the iPhone syncs" else "Off", if (sent) p.v else Color.White) { Share.send(listOf(game), !sent) }
                }
            }
            Txt(listOfNotNull(game.fileName, Library.origin(game), game.known?.let { "Recognised as $it" }).joinToString("\n"), 12f, weight = 500,
                colour = Color.White.copy(alpha = 0.6f), lines = 4)
            if (game.system == GameSystem.Arcade) ArcadeNotes(game)
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth()) { GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { App.back() } }
            Spacer(Modifier.height(if (short) 4.dp else 14.dp))
            if (wide) {
                Row(Modifier.widthIn(max = 1120.dp), horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    art(minOf(across * 0.42f, (tall - 100.dp) * aspect, 480.dp))
                    details(Modifier.weight(1f))
                }
            } else {
                art(minOf(across - 40.dp, 340.dp * aspect))
                Spacer(Modifier.height(22.dp))
                details(Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (App.controller) LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
    PadKeys { key -> (key == PadKey.Favorite).also { if (it) Library.toggleFavorite(game.id) } }
    if (renaming) RenameDialog(game) { renaming = false }
    if (removing) RemoveDialog(game) { removing = false }
}

/** The collections the game is in, ticked in a menu. */
@Composable
private fun CollectionsTile(game: Game) {
    var open by remember { mutableStateOf(false) }
    Box {
        GlassTile(Icons.Outlined.CollectionsBookmark, "Collections", Modifier.fillMaxWidth(), collectionsLine(game),
            if (Collections.of(game.id).isNotEmpty()) colours.v else Color.White) { open = true }
        DropdownMenu(open, { open = false }) { CollectionEntries(listOf(game.id)) { open = false } }
    }
}

/** Everything about the game's pictures, in one menu. */
@Composable
private fun ArtworkTile(game: Game) {
    var open by remember { mutableStateOf(false) }
    var styles by remember { mutableStateOf(false) }
    val p = colours

    @Composable
    fun entry(icon: ImageVector, text: String, tint: Color = Color.White, end: ImageVector? = null, action: () -> Unit) =
        DropdownMenuItem({ Txt(text, 15f, weight = 600, colour = tint) }, action, leadingIcon = { Icon(icon, null, Modifier.size(21.dp), if (tint == Color.White) p.v else tint) },
            trailingIcon = end?.let { { Icon(it, null, Modifier.size(20.dp), Color.White.copy(alpha = 0.7f)) } })

    Box {
        GlassTile(Icons.Outlined.Image, "Artwork", Modifier.fillMaxWidth(), when {
            Art.searching(game.id) -> "Looking for its cover…"
            Art.any(game.id) -> "Find, choose or remove its pictures"
            else -> "None yet"
        }) { styles = false; open = true }
        DropdownMenu(open && !styles, { open = false }) {
            entry(Icons.Outlined.AutoAwesome, "Find artwork automatically") { open = false; Art.lookAgain(game) }
            entry(Icons.Outlined.GridView, "Choose artwork") { open = false; App.open(Page.Covers(game.id)) }
            entry(Icons.Outlined.FilterNone, "Cover style", end = Icons.AutoMirrored.Rounded.KeyboardArrowRight) { styles = true }
            if (Art.any(game.id)) {
                entry(Icons.AutoMirrored.Outlined.Undo, "Reset to automatic artwork") { open = false; Art.reset(game) }
                entry(Icons.Outlined.DeleteOutline, "Remove artwork", p.rose) { open = false; Art.remove(game) }
            }
        }
        DropdownMenu(open && styles, { open = false }) {
            CoverStyle.entries.forEach { style ->
                entry(when (style) {
                    CoverStyle.Automatic -> Icons.Outlined.AutoAwesome
                    CoverStyle.Wide -> Icons.Outlined.CropLandscape
                    CoverStyle.Box -> Icons.Outlined.Inventory2
                    CoverStyle.Tall -> Icons.Outlined.CropPortrait
                }, style.label, end = if (style == Prefs.coverStyle) Icons.Rounded.Check else null) { open = false; Prefs.coverStyle = style }
            }
        }
    }
}

/**
 * The Saves section: each state (a tap plays from it; holding it, or X on a controller, offers Share and Delete), then a
 * card to import one from a file.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavesSection(game: Game, saves: List<SaveState>, saveFiles: SaveFileImport?) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf<SaveState?>(null) }
    var focused by remember { mutableStateOf<SaveState?>(null) }
    var deleting by remember { mutableStateOf<SaveState?>(null) }
    var working by remember { mutableStateOf(false) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || working) return@rememberLauncherForActivityResult
        working = true
        com.samgoldsteinm.kestrellab.KestrelApp.scope.launch {
            // An in-game save or a memory card picked here goes where saves go: as a state it would load nothing.
            val save = withContext(Dispatchers.IO) { runCatching { pickedIsSave(context, uri) }.getOrDefault(false) }
            if (save) {
                working = false
                val note = "That's a save file, not a save state. "
                when {
                    saveFiles != null -> saveFiles.take(listOf(uri), note)
                    ConsoleSaves.suits(game.system) -> App.notice = note + "Use Import saves, below, with a zip of the game's save folder."
                    else -> App.notice = note + "${game.system.label} saves can't be imported here."
                }
                return@launch
            }
            App.notice = try {
                var problem: String? = null
                val done = Session.withSaves(game.id) {
                    problem = try {
                        val input = context.contentResolver.openInputStream(uri) ?: throw java.io.IOException("no stream")
                        input.use { SaveStates.import(game.id, it) }
                        null
                    } catch (e: com.samgoldsteinm.kestrellab.emulation.StateImport.Problem) { e.message }
                    catch (e: java.io.IOException) { "That file couldn't be read." }
                    catch (e: SecurityException) { "That file couldn't be read." }
                }
                if (!done) "Close the game first, then import the state." else problem ?: ("Imported. It's under Saves; tap it to play from there." +
                    // Dolphin's states hold what was in the console's memory, not the memory card: the card stays this device's.
                    if (game.system == GameSystem.GameCube || game.system == GameSystem.Wii) " It holds what the game had in memory then, not its memory card: " +
                        "the game keeps saving to this device's card, and what it unlocked is in its save file." else "")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "That didn't work. There may not be enough space." }
            working = false
        }
    }
    Txt("Saves", 18f, weight = 800, modifier = Modifier.padding(top = 4.dp))
    if (saveFiles != null && game.system.states) Txt("A save file is what the game saved itself, with everything it unlocked; it's read when the game starts. " +
        "A save state is a snapshot of one moment.", 12f, weight = 500, colour = Color.White.copy(alpha = 0.6f))
    if (saves.isNotEmpty()) Txt("Hold one to share or delete it.", 12f, weight = 500, colour = Color.White.copy(alpha = 0.6f))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        saves.forEach { save ->
            Box(Modifier.onFocusChanged { if (it.hasFocus) focused = save else if (focused == save) focused = null }) {
                SaveTile(save, onLong = { menu = save }) { Session.play(game, save) }
                DropdownMenu(menu == save, { menu = null }) {
                    DropdownMenuItem({ Txt("Share", 15f, weight = 600) }, { menu = null; shareState(context, game, save) },
                        leadingIcon = { Icon(Icons.Outlined.Share, null, Modifier.size(21.dp), colours.v) })
                    DropdownMenuItem({ Txt("Delete", 15f, weight = 600, colour = colours.rose) }, { menu = null; deleting = save },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(21.dp), colours.rose) })
                }
            }
        }
        if (game.system.states) ImportTile(working) {
            runCatching { pick.launch(arrayOf("*/*")) }.onFailure { App.notice = "This device has no file picker." }
        }
    }
    if (saveFiles != null) SaveFileTile(saveFiles)
    PadKeys { key -> (key == PadKey.Secondary && focused != null).also { if (it) menu = focused } }
    deleting?.let { save -> Ask("Delete this save?", "It can't be brought back.", "Delete", { deleting = null }) { deleting = null; Session.delete(save) } }
}

/** Whether a file picked as a save state is an in-game save or a memory card instead. */
private fun pickedIsSave(context: android.content.Context, uri: android.net.Uri): Boolean {
    val resolver = context.contentResolver
    var name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
    var size = 0L
    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use {
        if (it.moveToFirst()) { name = it.getString(0) ?: name; size = if (it.isNull(1)) 0L else it.getLong(1) }
    }
    val head = resolver.openInputStream(uri)?.use { input -> ByteArray(64).let { bytes -> bytes.copyOf(maxOf(0, input.readNBytesCompat(bytes))) } } ?: ByteArray(0)
    return com.samgoldsteinm.kestrellab.emulation.StateImport.looksLikeSave(name, head, size)
}

private fun java.io.InputStream.readNBytesCompat(into: ByteArray): Int {
    var got = 0
    while (got < into.size) { val n = read(into, got, into.size - got); if (n < 0) break; got += n }
    return got
}

/** The last card in Saves: a state from a file, RetroArch's included. */
@Composable
private fun ImportTile(working: Boolean, action: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(168.dp).tap(12.dp, action = action), Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(4 / 3f).clip(shape).glass(12.dp, 0.18f), Alignment.Center) {
            if (working) CircularProgressIndicator(Modifier.size(28.dp), color = colours.v, strokeWidth = 3.dp)
            else Icon(Icons.Outlined.FileDownload, null, Modifier.size(34.dp), colours.v)
        }
        Txt("Import a save state", 13f, lines = 1)
        Txt(if (working) "Importing…" else "From a file, RetroArch's too", 11f, weight = 600, colour = Color.White.copy(alpha = 0.55f), lines = 1)
    }
}

/** Hands a copy of the state, named for its game, to whichever app the player picks. */
private fun shareState(context: android.content.Context, game: Game, save: SaveState) {
    com.samgoldsteinm.kestrellab.KestrelApp.scope.launch {
        val copy = withContext(Dispatchers.IO) { runCatching { SaveStates.shareCopy(save, game.title) }.getOrNull() }
        if (copy == null) { App.notice = "The state couldn't be copied to share. Check the free space."; return@launch }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".logs", copy)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/octet-stream")
            .putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .putExtra(android.content.Intent.EXTRA_SUBJECT, "${game.title}: ${save.label}")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri("", uri)
        runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share the save state").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { App.notice = "No app here can take the state." }
    }
}

/** The game's saves, newest first, looked up again whenever one is written or removed. */
@Composable
fun rememberSaves(game: Game): List<SaveState> {
    val saves by produceState(emptyList<SaveState>(), game.id, Session.savesChanged) {
        // The saves made every so often are on the rewind timeline, not here.
        value = withContext(Dispatchers.IO) { SaveStates.list(game.id).filter { !it.series } }
    }
    return saves
}

@Composable
fun SaveTile(save: SaveState, width: Dp = 168.dp, onLong: (() -> Unit)? = null, action: () -> Unit) {
    val picture by produceState<ImageBitmap?>(null, save.file.path, save.time) {
        value = withContext(Dispatchers.IO) { android.graphics.BitmapFactory.decodeFile(save.picture.path)?.asImageBitmap() }
    }
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.width(width).tap(12.dp, onLong = onLong, action = action), Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(4 / 3f).glow(Color.Black.copy(alpha = 0.5f), 12.dp, 8.dp, 5.dp).clip(shape).background(Color.Black).border(1.dp, edge(0.4f, 0.08f), shape)) {
            picture?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            // An imported state has no picture: a sign of where it came from instead.
            if (picture == null && save.imported) Icon(Icons.Outlined.FileDownload, null, Modifier.size(30.dp).align(Alignment.Center), Color.White.copy(alpha = 0.35f))
        }
        Txt(save.label, 13f, lines = 1)
        Txt(ago(save.time), 11f, weight = 600,
            colour = Color.White.copy(alpha = 0.55f), lines = 1)
    }
}

@Composable
fun Pill(text: String, modifier: Modifier = Modifier, action: () -> Unit) {
    Box(modifier.tap(21.dp, action = action).height(42.dp).widthIn(min = 60.dp).glass(21.dp, 0.22f).padding(horizontal = 16.dp), Alignment.Center) {
        Txt(text, 14f, lines = 1)
    }
}

/** PSP, Wii, Wii U and Vita: the game's saves out to a file, in the emulator's own layout, and back in. */
@Composable
private fun ConsoleSavesTiles(game: com.samgoldsteinm.kestrellab.library.Game) {
    var working by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var importing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<android.net.Uri?>(null) }
    fun work(what: suspend () -> String) {
        if (working) return
        working = true
        com.samgoldsteinm.kestrellab.KestrelApp.scope.launch {
            App.notice = try { what() } catch (problem: com.samgoldsteinm.kestrellab.library.SaveProblem) { problem.message!! }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "That didn't work. The file may not be readable, or there isn't enough space." }
            working = false
        }
    }
    val out = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) work { val n = ConsoleSaves.export(game, uri); "Saved $n ${if (n == 1) "file" else "files"}." }
    }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { importing = it }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        GlassTile(Icons.Outlined.FileUpload, "Export saves", Modifier.weight(1f), if (working) "Working…" else "A zip for ${game.system.label} emulators") {
            runCatching { out.launch("${game.title} saves.zip") }.onFailure { App.notice = "This device has no file picker." }
        }
        GlassTile(Icons.Outlined.FileDownload, "Import saves", Modifier.weight(1f), "From a zip") {
            runCatching { pick.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }.onFailure { App.notice = "This device has no file picker." }
        }
    }
    importing?.let { from ->
        Ask("Import these saves?", "Saves in the file replace the same saves of ${game.title}. Its current saves are backed up first, under Settings › Data › Save backup.", "Import", { importing = null }) {
            importing = null
            work { val n = ConsoleSaves.import(game, from); "Imported $n ${if (n == 1) "file" else "files"}." }
        }
    }
}

/** An arcade game's: what MAME says of its emulation, and what of its set is still missing (ArcadeSets). Read off the main thread. */
@Composable
private fun ArcadeNotes(game: Game) {
    val notes by produceState(emptyList<String>(), game.id, com.samgoldsteinm.kestrellab.library.SystemFiles.changed) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            listOfNotNull(com.samgoldsteinm.kestrellab.library.ArcadeSets.missing(game)) + com.samgoldsteinm.kestrellab.library.ArcadeSets.notes(game)
        }
    }
    notes.forEach { Txt(it, 12f, weight = 600, colour = Color.White.copy(alpha = 0.72f), lines = 6) }
}
