package com.samgoldsteinm.kestrellab.library

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The shapes of picture a game can have. `Box` is its main cover, and the others' stand-in. */
enum class ArtKind(val label: String, val caption: String, val ending: String, val note: String) {
    Wide("Wide", "Wide art", "wide", "Used on the game's page and on wide cards. Without one, its box art is."),
    Portrait("Portrait", "Tall art", "portrait", "Used on tall tiles and cards where several consoles are shown together."),
    Box("Box", "Box art", "cover", "The game's main cover, used wherever it has no other shape."),
    Banner("Banner", "Banner", "hero", "The picture behind the games in the Cinema layout.")
}

/** Which of a game's pictures leads its page, for every game. */
enum class CoverStyle(val label: String, val kind: ArtKind?) {
    Automatic("Automatic", null), Wide("Wide art", ArtKind.Wide), Box("Box art", ArtKind.Box), Tall("Tall art", ArtKind.Portrait)
}

/**
 * Game covers. Each is decoded once, away from the main thread, at about the size it is shown, and kept in memory while
 * there is room. A game without one shows a pattern in its console's colours (`GameArt`), and its box art is looked up
 * in the community's libretro-thumbnails collection.
 */
object Art {
    private val folder by lazy { File(KestrelApp.context.filesDir, "covers").apply { mkdirs() } }
    private val memory = object : LruCache<String, ImageBitmap>(
        min(Runtime.getRuntime().maxMemory() / 4, 320L shl 20).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val fields = LruCache<String, ImageBitmap>(64)
    private val decoding = Semaphore(4)

    /** Goes up when a game's cover changes, so everything showing it looks again. */
    private val revisions = mutableStateMapOf<String, Int>()

    fun file(id: String, kind: ArtKind = ArtKind.Box) = File(folder, "$id.${kind.ending}")
    /** Left when the player removes a game's pictures, so they aren't found again by themselves. */
    private fun removed(id: String) = File(folder, "$id.removed")
    /** Left when the player picks a picture of their own, so Fetch all artwork again leaves the game's artwork alone. */
    private fun mine(id: String) = File(folder, "$id.mine")

    /** Which shapes each game has, so nothing looks on the disk while it is drawn. */
    private val kinds = mutableStateMapOf<String, Set<ArtKind>>()
    private val shapes = listOf(ArtKind.Wide, ArtKind.Portrait, ArtKind.Box)

    init {
        KestrelApp.scope.launch {
            val there = withContext(Dispatchers.IO) {
                folder.list().orEmpty().mapNotNull { name -> shapes.firstOrNull { name.endsWith("." + it.ending) }?.let { name.removeSuffix("." + it.ending) to it } }
                    .groupBy({ it.first }, { it.second })
            }
            there.forEach { (id, has) -> if (id !in kinds) kinds[id] = has.toSet() }
        }
    }

    fun has(id: String, kind: ArtKind) = kind in kinds[id].orEmpty()
    fun any(id: String) = kinds[id].orEmpty().isNotEmpty()
    /** Whether the game has more than its main cover, so that the space it is shown in matters. */
    fun varied(id: String) = kinds[id].orEmpty().any { it != ArtKind.Box }

    private fun first(id: String, vararg order: ArtKind) = kinds[id].orEmpty().let { has -> order.firstOrNull { it in has } } ?: ArtKind.Box

    /** The picture for a space this many times as wide as it is tall; the main cover where that isn't known or one console is shown. */
    fun fitting(id: String, space: Float = 0f) = when {
        space <= 0f -> first(id, ArtKind.Box, ArtKind.Portrait, ArtKind.Wide)
        space > 1.1f -> first(id, ArtKind.Wide, ArtKind.Box, ArtKind.Portrait)
        else -> first(id, ArtKind.Portrait, ArtKind.Box, ArtKind.Wide)
    }

    /** The picture that leads the game's page. */
    fun leading(id: String) = when (Prefs.coverStyle) {
        CoverStyle.Automatic, CoverStyle.Wide -> fitting(id, 2f)
        CoverStyle.Box -> fitting(id)
        CoverStyle.Tall -> fitting(id, 0.6f)
    }

    /** The cover at about this many pixels on its longer side; null while it loads or when there is none. */
    @Composable
    fun cover(game: Game, pixels: Int, kind: ArtKind = fitting(game.id)): ImageBitmap? {
        val size = when { pixels <= 400 -> 400; pixels <= 900 -> 900; else -> 2000 }
        val start = "${game.id}/${kind.ending}/${revisions[game.id] ?: 0}"
        val key = "$start/$size"
        var image by remember(key) { mutableStateOf(memory.get(key)) }
        LaunchedEffect(key) {
            if (image == null) image = decode(file(game.id, kind), key, size)
            // The main cover is looked for even when only another shape was chosen.
            val missing = if (kind == ArtKind.Box) image == null else withContext(Dispatchers.IO) { !file(game.id).exists() }
            if (missing) lookUp(game)
        }
        // Another size of it does until this one is ready, rather than a moment without a cover.
        return image ?: listOf(900, 400, 2000).firstNotNullOfOrNull { memory.get("$start/$it") }
    }

    private suspend fun decode(file: File, key: String, size: Int): ImageBitmap? = decoding.withPermit {
        memory.get(key) ?: withContext(Dispatchers.IO) {
            if (!file.exists()) return@withContext null
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val longer = max(info.size.width, info.size.height)
                    if (longer > size) {
                        val scale = size.toFloat() / longer
                        decoder.setTargetSize(max(1, (info.size.width * scale).toInt()), max(1, (info.size.height * scale).toInt()))
                    }
                }.asImageBitmap()
            }.getOrNull()?.also { memory.put(key, it) }
        }
    }

    // ---- The picture behind Cinema -------------------------------------------------------------------------------

    /** How far down a tall picture the part that is shown begins. */
    const val HERO_TOP = 0.28f
    private val heroes = LruCache<String, ImageBitmap>(4)
    private val enlarging = Semaphore(1)
    private val heroRevisions = mutableStateMapOf<String, Int>()

    fun heroFile(id: String) = file(id, ArtKind.Banner)

    /**
     * The game's art for a whole screen: wide art made for it when there is some, otherwise its cover enlarged with care,
     * which a plain stretch is not. Null until it is ready; nothing waits for it.
     */
    @Composable
    fun hero(game: Game): ImageBitmap? {
        val key = "${game.id}/${revisions[game.id] ?: 0}/${heroRevisions[game.id] ?: 0}"
        var image by remember(key) { mutableStateOf(heroes.get(key)) }
        LaunchedEffect(key) {
            if (image == null) image = enlarging.withPermit {
                heroes.get(key) ?: withContext(Dispatchers.Default) { makeHero(game.id) }?.also { heroes.put(key, it) }
            }
            findHero(game)
        }
        return image
    }

    fun makeHero(id: String): ImageBitmap? = runCatching {
        if (heroFile(id).exists()) ImageDecoder.decodeBitmap(ImageDecoder.createSource(heroFile(id))).asImageBitmap()
        else if (file(id).exists()) enlarge(file(id)) else null
    }.onFailure { Log.w("kestrel-art", "no large picture", it) }.getOrNull()

    /** A cover at up to four times its size: sharpened a little, then enlarged along smooth curves rather than straight lines. */
    private fun enlarge(file: File): ImageBitmap {
        val whole = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longer = max(info.size.width, info.size.height)
            if (longer > 2000) decoder.setTargetSize(max(1, info.size.width * 2000 / longer), max(1, info.size.height * 2000 / longer))
        }.copy(Bitmap.Config.ARGB_8888, false)
        // Only the part that can be seen. The screen shows the same share of what is left, so it stays where it was.
        val w = whole.width
        val h = min(whole.height, max(1, (w / 1.3f).toInt()))
        val top = ((whole.height - h) * HERO_TOP).toInt()
        val tw = min(2000, w * 4)
        fun onCard(bitmap: Bitmap) = (bitmap.copy(Bitmap.Config.HARDWARE, false) ?: bitmap).asImageBitmap()
        if (tw < w * 1.2f) return onCard(Bitmap.createBitmap(whole, 0, top, w, h))
        val th = max(1, (h.toLong() * tw / w).toInt())
        val pixels = IntArray(w * h).also { whole.getPixels(it, 0, w, 0, top, w, h) }
        val result = IntArray(tw * th) { 255 shl 24 }
        val (acrossAt, acrossBy) = curve(w, tw)
        val (downAt, downBy) = curve(h, th)
        val wide = FloatArray(tw * h)
        val source = FloatArray(w * h)
        val sharp = FloatArray(w * h)
        for (shift in intArrayOf(16, 8, 0)) {
            for (i in pixels.indices) source[i] = ((pixels[i] shr shift) and 255).toFloat()
            for (y in 0 until h) for (x in 0 until w) {
                val at = y * w + x
                val left = if (x > 0) at - 1 else at
                val right = if (x < w - 1) at + 1 else at
                val up = if (y > 0) at - w else at
                val down = if (y < h - 1) at + w else at
                sharp[at] = source[at] + 0.18f * (4 * source[at] - source[left] - source[right] - source[up] - source[down])
            }
            for (y in 0 until h) for (x in 0 until tw) {
                var sum = 0f
                for (k in 0 until 4) sum += sharp[y * w + acrossAt[x * 4 + k]] * acrossBy[x * 4 + k]
                wide[y * tw + x] = sum
            }
            for (y in 0 until th) {
                val a = downAt[y * 4] * tw; val b = downAt[y * 4 + 1] * tw; val c = downAt[y * 4 + 2] * tw; val d = downAt[y * 4 + 3] * tw
                val wa = downBy[y * 4]; val wb = downBy[y * 4 + 1]; val wc = downBy[y * 4 + 2]; val wd = downBy[y * 4 + 3]
                for (x in 0 until tw) {
                    val value = wide[a + x] * wa + wide[b + x] * wb + wide[c + x] * wc + wide[d + x] * wd
                    result[y * tw + x] = result[y * tw + x] or ((value + 0.5f).toInt().coerceIn(0, 255) shl shift)
                }
            }
        }
        return onCard(Bitmap.createBitmap(result, tw, th, Bitmap.Config.ARGB_8888))
    }

    /** For each place in the larger line, the four places it comes from and how much of each (Catmull-Rom). */
    private fun curve(from: Int, to: Int): Pair<IntArray, FloatArray> {
        val places = IntArray(to * 4)
        val shares = FloatArray(to * 4)
        for (i in 0 until to) {
            val at = (i + 0.5f) * from / to - 0.5f
            val base = kotlin.math.floor(at).toInt()
            val t = at - base
            for (k in 0 until 4) places[i * 4 + k] = (base - 1 + k).coerceIn(0, from - 1)
            shares[i * 4] = ((-t + 2) * t - 1) * t / 2
            shares[i * 4 + 1] = ((3 * t - 5) * t * t + 2) / 2
            shares[i * 4 + 2] = ((-3 * t + 4) * t + 1) * t / 2
            shares[i * 4 + 3] = (t - 1) * t * t / 2
        }
        return places to shares
    }

    private val heroAsked = mutableSetOf<String>()

    /** Looks for wide art on SteamGridDB, as the iPhone app does, for a game it knows by exactly this name. */
    private fun findHero(game: Game) {
        if (BuildConfig.STEAMGRIDDB_KEY.isEmpty() || !Prefs.onlineCovers || heroFile(game.id).exists() || !heroAsked.add(game.id)) return
        KestrelApp.scope.launch {
            val found = fetching.withPermit {
                withContext(Dispatchers.IO) {
                    val none = File(folder, "${game.id}.nohero2")
                    if (removed(game.id).exists()) return@withContext false
                    if (none.exists() && System.currentTimeMillis() - none.lastModified() < 7 * DAY) return@withContext false
                    try {
                        val data = wideArt(game.title)
                        if (data == null) {
                            none.writeText("")
                            return@withContext false
                        }
                        // The player may have chosen one, or removed them all, while this was on its way.
                        !heroFile(game.id).exists() && !removed(game.id).exists() && keepHero(game.id, data)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (error: Exception) {
                        Log.w("kestrel-art", "no wide art for now", error)
                        false
                    }
                }
            }
            if (found) heroRevisions[game.id] = (heroRevisions[game.id] ?: 0) + 1
        }
    }

    /** Kept no larger than a screen shows, in a form that opens quickly. */
    private fun keepHero(id: String, data: ByteArray): Boolean {
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(data))) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = min(1f, 1240f / info.size.height)
            val w = max(1, (info.size.width * scale).toInt())
            val h = max(1, (info.size.height * scale).toInt())
            decoder.setTargetSize(w, h)
            val kept = min(w, (h * 2.6f).toInt().coerceAtLeast(1))
            decoder.crop = android.graphics.Rect((w - kept) / 2, 0, (w - kept) / 2 + kept, h)
        }
        val part = File(folder, "$id.heropart")
        return part.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) } && part.renameTo(heroFile(id))
    }

    private fun wideArt(name: String): ByteArray? {
        val title = Library.searchName(name)
        val wanted = key(title)
        if (wanted.isEmpty()) return null
        val game = ask("search/autocomplete/" + URLEncoder.encode(title, "UTF-8").replace("+", "%20"))
            .firstOrNull { key(it["name"]!!.jsonPrimitive.content) == wanted } ?: return null
        val pictures = ask("heroes/game/${game["id"]!!.jsonPrimitive.content}?types=static&nsfw=false&humor=false").take(6)
        // The most liked comes first; one of the next few is taken instead when only it is large enough to stay sharp.
        val best = pictures.firstOrNull { (it["width"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0) >= 3000 } ?: pictures.firstOrNull() ?: return null
        return get(best["url"]!!.jsonPrimitive.content)
    }

    /**
     * A tiny, softened picture of the cover's colours. Stretched over the screen it looks like a wide blur, for the
     * price of drawing one small picture. `wide` takes them from the wide art behind Cinema, when there is some.
     */
    @Composable
    fun field(game: Game, wide: Boolean = false, kind: ArtKind = fitting(game.id)): ImageBitmap? {
        val hero = wide && remember(game.id, heroRevisions[game.id]) { heroFile(game.id).exists() }
        val key = "${game.id}/${kind.ending}/${revisions[game.id] ?: 0}/${file(game.id, kind).exists()}" + if (hero) "/hero${heroRevisions[game.id] ?: 0}" else ""
        var image by remember(key) { mutableStateOf(fields.get(key)) }
        LaunchedEffect(key) {
            if (image == null) image = withContext(Dispatchers.IO) { soften(game, if (hero) heroFile(game.id) else file(game.id, kind)) }.also { fields.put(key, it) }
        }
        return image
    }

    private fun soften(game: Game, from: File): ImageBitmap {
        val w = 96
        val h = 72
        val pixels = IntArray(w * h)
        val small = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(from)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                // Cut to the screen's shape from the middle, then shrunk.
                val scale = max(w.toFloat() / info.size.width, h.toFloat() / info.size.height)
                val sw = max(w, Math.round(info.size.width * scale))
                val sh = max(h, Math.round(info.size.height * scale))
                decoder.setTargetSize(sw, sh)
                decoder.crop = android.graphics.Rect((sw - w) / 2, (sh - h) / 2, (sw - w) / 2 + w, (sh - h) / 2 + h)
            }
        }.getOrNull()
        if (small != null) {
            small.copy(Bitmap.Config.ARGB_8888, false).getPixels(pixels, 0, w, 0, 0, w, h)
        } else {
            val a = game.system.colour
            for (y in 0 until h) for (x in 0 until w) {
                val light = 1f - 0.6f * (x.toFloat() / w + y.toFloat() / h) / 2
                pixels[y * w + x] = Color(a.red * light, a.green * light, a.blue * light).toArgb()
            }
        }
        val channels = Array(3) { c -> FloatArray(w * h) { ((pixels[it] shr (16 - 8 * c)) and 255).toFloat() } }
        for (channel in channels) repeat(3) { blur(channel, w, h, 8) }
        for (i in pixels.indices) {
            val r = channels[0][i]; val g = channels[1][i]; val b = channels[2][i]
            val grey = 0.213f * r + 0.715f * g + 0.072f * b
            fun richer(v: Float) = (grey + (v - grey) * 1.35f).toInt().coerceIn(0, 255)
            pixels[i] = (255 shl 24) or (richer(r) shl 16) or (richer(g) shl 8) or richer(b)
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** A box blur both ways; three of them in a row are as smooth as a true one. */
    private fun blur(values: FloatArray, w: Int, h: Int, radius: Int) {
        fun line(start: Int, step: Int, count: Int) {
            val copy = FloatArray(count) { values[start + it * step] }
            var sum = 0f
            for (i in -radius..radius) sum += copy[i.coerceIn(0, count - 1)]
            for (i in 0 until count) {
                values[start + i * step] = sum / (2 * radius + 1)
                sum += copy[min(count - 1, i + radius + 1)] - copy[max(0, i - radius)]
            }
        }
        for (y in 0 until h) line(y * w, 1, w)
        for (x in 0 until w) line(x, w, h)
    }

    /** The faint squares on a generated cover, one pixel each, seeded by the title: the same game always gets the same. */
    fun pattern(game: Game): ImageBitmap = fields.get("pattern/${game.title}") ?: run {
        var state = 1469598103934665603L
        game.title.codePoints().forEach { state = (state xor it.toLong()) * 1099511628211L }
        val pixels = IntArray(PATTERN_WIDTH * PATTERN_HEIGHT) {
            state = state * 6364136223846793005L + 1442695040888963407L
            val value = ((state ushr 33) and 0xFFFF) / 65535f
            if (value > 0.52f) ((value - 0.5f) * 0.42f * 255).toInt() shl 24 or 0xFFFFFF else 0
        }
        Bitmap.createBitmap(pixels, PATTERN_WIDTH, PATTERN_HEIGHT, Bitmap.Config.ARGB_8888).asImageBitmap()
            .also { fields.put("pattern/${game.title}", it) }
    }
    const val PATTERN_WIDTH = 6
    const val PATTERN_HEIGHT = 12

    // ---- Choosing and finding covers ------------------------------------------------------------------------------

    private fun changed(id: String, kind: ArtKind = ArtKind.Box) {
        kinds[id] = shapes.filter { file(id, it).exists() }.toSet()
        if (kind == ArtKind.Banner) heroRevisions[id] = (heroRevisions[id] ?: 0) + 1 else revisions[id] = (revisions[id] ?: 0) + 1
    }

    /** A picture of the player's own. A copy is kept, so it stays when the picture is deleted. */
    fun choose(game: Game, picture: Uri, kind: ArtKind = ArtKind.Box) {
        KestrelApp.scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { put(game.id, KestrelApp.context.contentResolver.openInputStream(picture)!!.use { it.readBytes() }, kind) }.getOrDefault(false)
                    .also { if (it) runCatching { mine(game.id).writeText("") } }
            }
            if (ok) changed(game.id, kind)
            App.notice = if (ok) "That's its ${kind.caption.lowercase()} now." else "That picture couldn't be used. Try another."
        }
    }

    /** Takes every picture of the game's away, and leaves it without until the player asks for one. */
    fun remove(game: Game) {
        KestrelApp.scope.launch {
            withContext(Dispatchers.IO) {
                clear(game.id)
                removed(game.id).writeText("")
            }
            forget(game.id)
            App.notice = "Its artwork was removed."
        }
    }

    private fun clear(id: String) {
        ArtKind.entries.forEach { file(id, it).delete() }
        mine(id).delete()
        for (mark in listOf("nohero2", "nowide2", "noportrait2")) File(folder, "$id.$mark").delete()
    }

    /**
     * A game was just recognised, so its cover may now be found under its database name: the note that none was found is
     * dropped. Off the main thread. Whether it has no cover yet.
     */
    fun missing(id: String): Boolean {
        if (file(id).exists() || removed(id).exists()) return false
        File(folder, "$id.none3").delete()
        File(folder, "$id.none").delete()
        return true
    }

    /** Then, on the main thread: looked for again the next time it is shown. */
    fun askAgain(id: String) {
        asked.remove(id)
        changed(id)
    }

    private fun forget(id: String) {
        heroAsked.remove(id)
        ArtKind.entries.forEach { fetched.remove("$id/$it") }
        changed(id)
        changed(id, ArtKind.Banner)
    }

    /** Gives up the player's own choices for what is found automatically. Nothing is lost when that can't be asked. */
    fun reset(game: Game) = lookAgain(game, true)

    private val fetched = mutableSetOf<String>()

    /** Looks for one shape of picture the player would like to see, when the game has none. */
    fun fetch(game: Game, kind: ArtKind) {
        if (!catalog || !Prefs.onlineCovers || kind == ArtKind.Box || has(game.id, kind) || !fetched.add("${game.id}/$kind")) return
        KestrelApp.scope.launch {
            val found = fetching.withPermit {
                withContext(Dispatchers.IO) {
                    val none = File(folder, "${game.id}.no${kind.ending}2")
                    if (file(game.id, kind).exists() || removed(game.id).exists()) return@withContext false
                    if (none.exists() && System.currentTimeMillis() - none.lastModified() < 7 * DAY) return@withContext false
                    try {
                        val data = catalogCover(game.title, kind)
                        if (data == null) none.writeText("")
                        data != null && !file(game.id, kind).exists() && !removed(game.id).exists() && put(game.id, data, kind)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (error: Exception) {
                        Log.w("kestrel-art", "no ${kind.ending} art for now", error)
                        false
                    }
                }
            }
            if (found) changed(game.id, kind)
        }
    }

    /** Finds a game's cover by itself again. The one it has stays until there is another; `all` gives up the other shapes too. */
    fun lookAgain(game: Game, all: Boolean = false) {
        if (searching(game.id)) return
        KestrelApp.scope.launch {
            working[game.id] = true
            try {
                val data = withContext(Dispatchers.IO) { find(game) }
                if (all) {
                    withContext(Dispatchers.IO) { clear(game.id); removed(game.id).delete() }
                    val found = data != null && put(game.id, data)
                    forget(game.id)
                    App.notice = if (found) "Its automatic artwork is back." else "No automatic artwork was found for it."
                } else if (data != null && put(game.id, data)) {
                    changed(game.id)
                    App.notice = "Found a cover."
                } else App.notice = "No cover was found under this game's name."
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                Log.w("kestrel-art", "no cover for now", error)
                App.notice = "Covers can't be looked up right now. Check the connection and try again."
            } finally {
                working.remove(game.id)
            }
        }
    }

    /** Games whose cover is being looked for now. */
    private val working = mutableStateMapOf<String, Boolean>()
    fun searching(id: String) = id in working

    private suspend fun put(id: String, data: ByteArray, kind: ArtKind = ArtKind.Box): Boolean = withContext(Dispatchers.IO) {
        val ok = if (kind == ArtKind.Banner) runCatching { keepHero(id, data) }.getOrDefault(false) else {
            val part = File(folder, "$id.${kind.ending}part")
            part.writeBytes(data)
            (valid(part) && part.renameTo(file(id, kind))).also { if (!it) part.delete() }
        }
        if (ok) removed(id).delete()
        ok
    }

    // ---- Covers to choose from -----------------------------------------------------------------------------------

    /** Whether SteamGridDB can be asked too: this build has its login. */
    val catalog: Boolean get() = BuildConfig.STEAMGRIDDB_KEY.isNotEmpty()

    class Choice(val name: String, val from: String, val preview: () -> ByteArray?, val whole: () -> ByteArray?)
    /** What was found, and which places couldn't be asked. */
    class Choices(val covers: List<Choice>, val silent: List<String>, /** The right shape was nowhere, so these have others. */ val otherShapes: Boolean = false)

    suspend fun search(system: GameSystem, name: String, kind: ArtKind = ArtKind.Box): Choices = withContext(Dispatchers.IO) {
        val wanted = key(name)
        val silent = mutableListOf<String>()
        var other = false
        suspend fun asking(place: String, ask: suspend () -> List<Choice>): List<Choice> = try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            Log.w("kestrel-art", "$place didn't answer", error)
            silent += place
            emptyList()
        }
        if (wanted.length < 2) return@withContext Choices(emptyList(), silent)
        val boxes = if (kind != ArtKind.Box || system.coverCollection.isEmpty()) emptyList() else asking("The box art collection") {
            fun distance(key: String) = when { key == wanted -> 0; key.startsWith(wanted) -> 1; wanted.length >= 4 && wanted in key -> 2; key.length >= 4 && wanted.startsWith(key) -> 3; else -> 9 }
            listing(system).map { it.first to distance(it.second) }.filter { it.second < 9 }.sortedWith(compareBy({ it.second }, { it.first.length })).take(18)
                .map { (box, _) -> Choice(box, "Box art", { picture(system, box) }, { picture(system, box) }) }
        }
        // Box scans come from the collection; where it has none, upright art does instead.
        val more = if (!catalog || boxes.isNotEmpty()) emptyList() else asking("SteamGridDB") {
            val found = ask("search/autocomplete/" + path(name))
            val game = found.firstOrNull { key(it.word("name").orEmpty()) == wanted } ?: found.firstOrNull()
            val shaped = game?.let { pictures(it.word("id")!!, kind) }.orEmpty()
            val some = if (shaped.isNotEmpty() || game == null || kind == ArtKind.Banner) shaped
                else ask("grids/game/${game.word("id")}?$CALM").also { other = it.isNotEmpty() }
            some.take(18).map { grid ->
                Choice(game?.word("name").orEmpty(), "SteamGridDB", { (grid.word("thumb") ?: grid.word("url"))?.let { get(it) } }, { grid.word("url")?.let { get(it) } })
            }
        }
        Choices(boxes + more, silent, other)
    }

    suspend fun preview(choice: Choice): ImageBitmap? = fetching.withPermit {
        withContext(Dispatchers.IO) {
            runCatching {
                choice.preview()?.let { data ->
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(data))) { decoder, info, _ ->
                        val scale = min(1f, 400f / max(info.size.width, info.size.height))
                        decoder.setTargetSize(max(1, (info.size.width * scale).toInt()), max(1, (info.size.height * scale).toInt()))
                    }.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    suspend fun use(game: Game, choice: Choice, kind: ArtKind = ArtKind.Box): Boolean {
        val ok = runCatching { withContext(Dispatchers.IO) { choice.whole() }?.let { put(game.id, it, kind) } }.getOrNull() == true
        if (ok) withContext(Dispatchers.IO) { runCatching { mine(game.id).writeText("") } }
        if (ok) changed(game.id, kind)
        return ok
    }

    private fun path(name: String) = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    private fun JsonObject.word(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun ask(path: String): List<JsonObject> = get("https://www.steamgriddb.com/api/v2/$path", BuildConfig.STEAMGRIDDB_KEY)
        ?.let { Json.parseToJsonElement(String(it)).jsonObject["data"]?.jsonArray?.map { item -> item.jsonObject } }.orEmpty()

    private const val CALM = "types=static&nsfw=false&humor=false"

    /** SteamGridDB's pictures of one shape, the most liked first. */
    private fun pictures(id: String, kind: ArtKind): List<JsonObject> = when (kind) {
        ArtKind.Wide -> ask("grids/game/$id?dimensions=920x430,460x215&$CALM")
        ArtKind.Banner -> ask("heroes/game/$id?$CALM")
        ArtKind.Portrait, ArtKind.Box -> ask("grids/game/$id?dimensions=600x900&$CALM")
    }

    /** SteamGridDB's favourite, for a game it knows by exactly this name. */
    private fun catalogCover(name: String, kind: ArtKind = ArtKind.Box): ByteArray? {
        val title = Library.searchName(name)
        val wanted = key(title)
        if (!catalog || wanted.isEmpty()) return null
        val game = ask("search/autocomplete/" + path(title)).firstOrNull { key(it.word("name").orEmpty()) == wanted } ?: return null
        val id = game.word("id") ?: return null
        // A main cover of any shape is better than none.
        return pictures(id, kind).ifEmpty { if (kind == ArtKind.Box) ask("grids/game/$id?$CALM") else emptyList() }.firstOrNull()?.word("url")?.let { get(it) }
    }

    private fun valid(file: File) = runCatching {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, _, _ -> decoder.setTargetSampleSize(8) }
    }.isSuccess

    /**
     * Every game without a cover, looked up one after another, four at a time, however recently there was none. Again:
     * every game's automatic artwork, looked up afresh and replaced where something is found; pictures the player chose
     * and games whose artwork they removed are left alone.
     */
    object All {
        var running by mutableStateOf(false)
            private set
        var total by mutableIntStateOf(0)
            private set
        var done by mutableIntStateOf(0)
            private set
        var found by mutableIntStateOf(0)
            private set
        var report by mutableStateOf<String?>(null)
            private set
        private var job: Job? = null

        fun start(again: Boolean = false) {
            if (running) return
            running = true
            total = 0
            done = 0
            found = 0
            report = null
            job = KestrelApp.scope.launch {
                var unasked = 0
                var stopped = true
                try {
                    val games = Library.games
                    val waiting = ArrayDeque(withContext(Dispatchers.IO) {
                        games.filter { !removed(it.id).exists() && if (again) !mine(it.id).exists() else !file(it.id).exists() }
                    })
                    total = waiting.size
                    List(4) {
                        launch {
                            while (true) {
                                // Nothing is looked up while a game needs the device.
                                while (App.playing != null) delay(2000)
                                val game = waiting.removeFirstOrNull() ?: break
                                working[game.id] = true
                                try {
                                    val data = withContext(Dispatchers.IO) { withTimeout(30_000) { find(game) } }
                                    if (data != null && !(again && mine(game.id).exists()) && put(game.id, data)) {
                                        found++
                                        // The other shapes are looked for again when next shown (only once this one came, so the connection works).
                                        if (again) {
                                            withContext(Dispatchers.IO) {
                                                listOf(ArtKind.Wide, ArtKind.Portrait, ArtKind.Banner).forEach { file(game.id, it).delete() }
                                                for (mark in listOf("nohero2", "nowide2", "noportrait2")) File(folder, "${game.id}.$mark").delete()
                                            }
                                            forget(game.id)
                                        } else changed(game.id)
                                    }
                                } catch (_: TimeoutCancellationException) {
                                    unasked++
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (error: Exception) {
                                    Log.w("kestrel-art", "no cover for now", error)
                                    unasked++
                                } finally {
                                    working.remove(game.id)
                                }
                                done++
                            }
                        }
                    }.joinAll()
                    stopped = false
                } finally {
                    running = false
                    report = when {
                        stopped -> "Stopped after $done of $total. $found found."
                        total == 0 -> if (again) "No game has artwork found automatically." else "Every game has a cover."
                        unasked == total -> "The places covers come from didn't answer. Check the connection and try again."
                        else -> (if (again) "Fetched again for $found of $total. Your own picks stayed." else "Found $found of $total.") + if (unasked > 0) " $unasked couldn't be asked about: try those again later." else ""
                    }
                }
            }
        }

        fun stop() { job?.cancel() }
    }

    private val asked = mutableSetOf<String>()
    private val fetching = Semaphore(4)

    private fun lookUp(game: Game) {
        if (!Prefs.onlineCovers || !asked.add(game.id)) return
        KestrelApp.scope.launch {
            val found = fetching.withPermit {
                withContext(Dispatchers.IO) {
                    // Another mark once there is a second place to ask, so games without one are looked up there too.
                    val none = File(folder, game.id + if (catalog) ".none3" else ".none")
                    if (removed(game.id).exists()) return@withContext false
                    // Not found last time: ask again after a week, not at every start.
                    if (none.exists() && System.currentTimeMillis() - none.lastModified() < 7 * DAY) return@withContext false
                    try {
                        withContext(Dispatchers.Main) { working[game.id] = true }
                        val data = find(game)
                        if (data == null) {
                            none.writeText("")
                            return@withContext false
                        }
                        // The player may have chosen one, or removed them all, while this was on its way.
                        !file(game.id).exists() && !removed(game.id).exists() && put(game.id, data)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (error: Exception) {
                        // No connection: try again at the next start.
                        Log.w("kestrel-art", "no cover for now", error)
                        false
                    } finally {
                        withContext(Dispatchers.Main + NonCancellable) { working.remove(game.id) }
                    }
                }
            }
            if (found) changed(game.id)
        }
    }

    private const val DAY = 86_400_000L
    private const val RAW = "https://raw.githubusercontent.com/libretro-thumbnails"

    /** The community's box art first, then SteamGridDB. An exception when nothing was found and a place couldn't be asked. */
    private suspend fun find(game: Game): ByteArray? {
        val box = try {
            Result.success(boxArt(game))
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            Result.failure(error)
        }
        return box.getOrNull() ?: catalogCover(game.title) ?: box.getOrThrow()
    }

    private suspend fun boxArt(game: Game): ByteArray? {
        if (game.system.coverCollection.isEmpty()) return null
        // The collection names its pictures as the database names the games: a recognised game's name is the surest.
        game.known?.let { known -> picture(game.system, known.map { if (it in "&*/:`<>?\\|\"") '_' else it }.joinToString("")) }?.let { return it }
        val direct = game.originalName.map { if (it in "&*/:`<>?\\|\"") '_' else it }.joinToString("")
        picture(game.system, direct)?.let { return it }
        val name = bestMatch(game.title, listing(game.system)) ?: return null
        return picture(game.system, name)
    }

    /** Some names in the collection are links to another file in the same folder; GitHub sends the other's name instead. */
    private fun picture(system: GameSystem, name: String, links: Int = 2): ByteArray? {
        val encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val data = get("$RAW/${system.coverCollection}/master/Named_Boxarts/$encoded.png") ?: return null
        if (data.size < 512 && links > 0) {
            val target = String(data).trim()
            if (target.endsWith(".png") && '/' !in target) return picture(system, target.removeSuffix(".png"), links - 1)
        }
        return data
    }

    /** Null when it isn't there; an exception when it couldn't be asked. */
    private fun get(address: String, login: String? = null): ByteArray? {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("User-Agent", "KestrelLab")
        if (login != null) connection.setRequestProperty("Authorization", "Bearer $login")
        try {
            return when (val status = connection.responseCode) {
                200 -> connection.inputStream.use { it.readBytes() }
                404 -> null
                else -> throw java.io.IOException("HTTP $status")
            }
        } finally {
            connection.disconnect()
        }
    }

    private val listings = mutableMapOf<GameSystem, List<Pair<String, String>>>()
    private val listingLock = Mutex()

    /** The names of every box in one console's collection, with their keys. Kept on disk for two weeks. */
    private suspend fun listing(system: GameSystem): List<Pair<String, String>> = listingLock.withLock {
        listings[system]?.let { return it }
        val file = File(KestrelApp.context.cacheDir, "covers-${system.id}.txt")
        if (!file.exists() || System.currentTimeMillis() - file.lastModified() > 14 * DAY) {
            fun tree(reference: String) = Json.parseToJsonElement(String(
                get("https://api.github.com/repos/libretro-thumbnails/${system.coverCollection}/git/trees/$reference") ?: ByteArray(0)))
                .jsonObject["tree"]!!.jsonArray.map { it.jsonObject }
            runCatching {
                val boxes = tree("master").first { it["path"]!!.jsonPrimitive.content == "Named_Boxarts" }
                val names = tree(boxes["sha"]!!.jsonPrimitive.content).map { it["path"]!!.jsonPrimitive.content }
                    .filter { it.endsWith(".png") }.map { it.removeSuffix(".png") }
                file.writeText(names.joinToString("\n"))
            }.onFailure { if (!file.exists()) throw it } // an old list is better than none
        }
        file.readLines().map { it to key(it) }.also { listings[system] = it }
    }

    /** A name as comparable words: no region tags, punctuation, articles or accents. */
    internal fun key(name: String): String = keys.get(name) ?: run {
        val untagged = name.replace(TAGS, "")
        Normalizer.normalize(untagged, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()
            .split(GAPS).filter { it.isNotEmpty() && it != "the" && it != "and" }.joinToString("").also { keys.put(name, it) }
    }
    private val keys = LruCache<String, String>(20_000)
    private val TAGS = Regex("""\s*[(\[][^)\]]*[)\]]""")
    private val ACCENTS = Regex("""\p{Mn}""")
    private val GAPS = Regex("""[^\p{L}\p{N}]+""")

    private fun bestMatch(title: String, listed: List<Pair<String, String>>): String? {
        val wanted = key(title)
        if (wanted.length < 3) return null
        val matches = listed.filter { it.second == wanted }
            .ifEmpty { if (wanted.length >= 6) listed.filter { it.second.startsWith(wanted) } else emptyList() }
        fun rank(name: String) = when {
            "(USA" in name -> 0
            "(World" in name -> 1
            "(Europe" in name -> 2
            else -> 3
        }
        return matches.map { it.first }.minWithOrNull(compareBy({ rank(it) }, { it.length }))
    }
}
