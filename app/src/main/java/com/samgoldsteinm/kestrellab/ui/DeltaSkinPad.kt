package com.samgoldsteinm.kestrellab.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.DeltaAction
import com.samgoldsteinm.kestrellab.emulation.DeltaLayout
import com.samgoldsteinm.kestrellab.emulation.DeltaSkin
import com.samgoldsteinm.kestrellab.emulation.DeltaTarget
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.SkinRect
import com.samgoldsteinm.kestrellab.library.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot

/**
 * An imported skin laid out on a screen of `width` by `height` pixels, as the iPhone's DeltaSkinPlayArea does: upright it
 * is as wide as the screen and sits at the bottom; sideways it fits the screen, in the middle. The game's picture goes
 * where the skin says; otherwise above it upright, and behind it sideways.
 */
class DeltaPlaced(val skin: DeltaSkin, val layout: DeltaLayout, val width: Int, val height: Int) {
    val landscape = width > height
    /** Upright as wide as the screen unless that makes it taller than the screen; sideways it fits. */
    val scale = (width / layout.mapW).let { wide -> if (!landscape && layout.mapH * wide <= height) wide else minOf(wide, height / layout.mapH) }
    val skinW = layout.mapW * scale
    val skinH = layout.mapH * scale
    val left = (width - skinW) / 2
    val top = if (landscape) (height - skinH) / 2 else height - skinH

    /** A rectangle of the skin's, in screen pixels. */
    fun place(r: SkinRect) = SkinRect(left + r.x * scale, top + r.y * scale, r.w * scale, r.h * scale)

    /** The skin's picture is see-through where it says, or sideways when the game's picture is behind it. */
    val alpha = if (layout.translucent || (landscape && layout.screen == null)) 0.7f else 1f

    /** The DS's two screens, each fitted in the place the skin gives it at its own shape: the top screen first. */
    private val dsPlaces: List<Pair<SkinRect, SkinRect>> = if (layout.dsScreens.size != 2) emptyList() else
        layout.dsScreens.sortedBy { it.touch }.map { screen ->
            val area = place(screen.output)
            val shape = screen.input.w / screen.input.h
            val w = minOf(area.w, area.h * shape)
            val h = w / shape
            screen.crop to SkinRect(area.cx - w / 2, area.cy - h / 2, w, h)
        }

    /** The host's pieces (Native.pieces): crop and place for each screen, the touch screen last. Null with one picture. */
    val pieces: FloatArray? = if (dsPlaces.isEmpty()) null else dsPlaces.flatMap { (crop, at) ->
        listOf(crop.x, crop.y, crop.w, crop.h, at.x, at.y, at.w, at.h)
    }.toFloatArray()

    /** Where a finger reaches the DS's touch screen, when the skin places it. */
    val touchScreen: SkinRect? = dsPlaces.lastOrNull()?.second?.takeIf { layout.dsScreens.any { it.touch } }

    /** The space for the picture, in pixels, for Session.area. */
    val picture: android.graphics.Rect = when {
        dsPlaces.isNotEmpty() -> {
            val a = dsPlaces[0].second; val b = dsPlaces[1].second
            android.graphics.Rect(minOf(a.x, b.x).toInt(), minOf(a.y, b.y).toInt(), maxOf(a.right, b.right).toInt(), maxOf(a.bottom, b.bottom).toInt())
        }
        layout.screen != null -> place(layout.screen).let { android.graphics.Rect(it.x.toInt(), it.y.toInt(), it.right.toInt(), it.bottom.toInt()) }
        landscape -> android.graphics.Rect(0, 0, width, height)
        else -> android.graphics.Rect(0, 0, width, maxOf(top.toInt(), 1))
    }

    /** The topmost item under a point, as the iPhone's views take a touch: the last drawn. */
    fun itemAt(x: Float, y: Float): Int {
        for (i in layout.items.indices.reversed()) if (place(layout.items[i].hit).contains(x, y)) return i
        return -1
    }

    companion object {
        /** The skin's layout for this screen, when this game has a skin and it has one for this orientation. */
        fun of(skin: DeltaSkin?, width: Int, height: Int): DeltaPlaced? {
            skin ?: return null
            val tablet = KestrelApp.context.resources.configuration.smallestScreenWidthDp >= 600
            val layout = skin.layout(width > height, tablet) ?: return null
            return DeltaPlaced(skin, layout, width, height)
        }

        /** The one laid out on the game's screen now, for the self-test. */
        @Volatile var current: DeltaPlaced? = null
    }
}

/**
 * A skin's pictures. PDFs are drawn once at the size they are shown (Android's PdfRenderer) and kept, on disk and in
 * memory; PNGs are read as they are. Always off the main thread.
 */
object SkinImages {
    private val memory = object : LruCache<String, Bitmap>(48 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val drawing = Any()

    /** `file` as a picture about `w` by `h` pixels (a PNG keeps its own size). Null if it can't be read. */
    fun get(skin: DeltaSkin, file: File, w: Int, h: Int): Bitmap? {
        val pdf = file.extension.equals("pdf", ignoreCase = true)
        val width = w.coerceIn(1, 4096)
        val height = h.coerceIn(1, 4096)
        val key = if (pdf) "${file.path}@${width}x$height" else file.path
        memory.get(key)?.let { return it }
        val made = if (pdf) pdf(skin, file, width, height) else runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
        made?.let { memory.put(key, it) }
        return made
    }

    private fun pdf(skin: DeltaSkin, file: File, w: Int, h: Int): Bitmap? {
        val kept = File(KestrelApp.context.cacheDir, "skin-images/${skin.id}/${file.nameWithoutExtension}-${w}x$h.png")
        if (kept.isFile) runCatching { BitmapFactory.decodeFile(kept.path) }.getOrNull()?.let { return it }
        val bitmap = synchronized(drawing) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        if (renderer.pageCount < 1) return@runCatching null
                        renderer.openPage(0).use { page ->
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                        }
                    }
                }
            }.getOrNull()
        } ?: return null
        runCatching {
            kept.parentFile?.mkdirs()
            kept.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return bitmap
    }
}

/** A skin's picture at a size, drawn or read off the main thread; null until it is ready. */
@Composable
fun rememberSkinImage(skin: DeltaSkin, file: File?, w: Int, h: Int): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, skin.id, file, w, h) {
        value = file?.let { withContext(Dispatchers.IO) { SkinImages.get(skin, it, w, h)?.asImageBitmap() } }
    }
    return image
}

/** What a skin's own buttons do besides pressing the game's, as on the iPhone (PlayerView.skinAction). */
fun skinAction(game: Game, action: DeltaAction, pressed: Boolean) {
    if (!pressed) return
    when (action) {
        DeltaAction.Menu -> Session.pause()
        DeltaAction.Rewind -> Session.openRewind()
        DeltaAction.QuickSave -> if (game.system.states) Session.save()
        DeltaAction.QuickLoad -> if (game.system.states && Session.online == null) KestrelApp.scope.launch {
            val newest = withContext(Dispatchers.IO) { SaveStates.list(game.id).firstOrNull { !it.automatic } }
            if (newest != null) Session.load(newest) else App.notice = "There's no save state yet. Quick save makes one."
        }
        DeltaAction.ToggleFastForward -> Session.changeSpeed(if (Session.speed == 1f) 2f else 1f)
        // Held: the touch buttons carry it (Pad.FAST), as a controller's fast-forward button does.
        DeltaAction.FastForward -> {}
    }
}

/**
 * The imported skin over the game: its picture, and its items felt where the skin says. Fingers slide from one button to
 * the next; a finger that starts on a stick keeps it; one that lands on no item touches the picture (the DS's touch
 * screen, where the skin places it). A tap for each new press, as with Kestrel's own buttons.
 */
@Composable
fun DeltaSkinPad(placed: DeltaPlaced, game: Game) {
    val layout = placed.layout
    val view = LocalView.current
    val art = rememberSkinImage(placed.skin, layout.image, placed.skinW.toInt(), placed.skinH.toInt())
    val thumbs = layout.items.map { item ->
        item.thumb?.let { rememberSkinImage(placed.skin, it.image, (it.w * placed.scale).toInt(), (it.h * placed.scale).toInt()) }
    }
    var pressed by remember { mutableStateOf(emptySet<Int>()) }
    var leans by remember { mutableStateOf(mapOf<Int, Offset>()) }
    DisposableEffect(placed) {
        DeltaPlaced.current = placed
        onDispose { DeltaPlaced.current = null; Pads.touch(0); Pads.point(null) }
    }
    Canvas(Modifier.fillMaxSize().pointerInput(placed) {
        val fingers = HashMap<PointerId, Int>()
        val sticks = HashMap<PointerId, Int>()
        var pen: PointerId? = null
        var held = 0
        var acting = emptySet<DeltaAction>()
        val lean = HashMap<Int, Offset>()
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    for (change in event.changes) {
                        val at = change.position
                        if (change.pressed && !change.previousPressed) {
                            val i = placed.itemAt(at.x, at.y)
                            if (i >= 0 && layout.items[i].target is DeltaTarget.Stick) sticks[change.id] = i
                            else if (i < 0 && pen == null && (placed.touchScreen == null || placed.touchScreen.contains(at.x, at.y))) pen = change.id
                        }
                        val stick = sticks[change.id]
                        when {
                            stick != null -> {
                                val box = placed.place(layout.items[stick].frame)
                                val index = (layout.items[stick].target as DeltaTarget.Stick).index
                                if (change.pressed) {
                                    var v = Offset((at.x - box.cx) / (box.w / 2), (at.y - box.cy) / (box.h / 2))
                                    val far = v.getDistance()
                                    if (far > 1f) v /= far
                                    lean[index] = v
                                } else {
                                    lean.remove(index)
                                    sticks.remove(change.id)
                                }
                            }
                            change.id == pen -> {
                                Pads.point(if (change.pressed) at else null)
                                if (!change.pressed) pen = null
                            }
                            change.pressed -> fingers[change.id] = placed.itemAt(at.x, at.y)
                            else -> fingers.remove(change.id)
                        }
                        change.consume()
                    }
                    var now = 0
                    val actions = mutableSetOf<DeltaAction>()
                    for (i in fingers.values) {
                        if (i < 0) continue
                        val item = layout.items[i]
                        when (val target = item.target) {
                            is DeltaTarget.Buttons -> now = now or target.bits
                            is DeltaTarget.Action -> {
                                actions += target.action
                                if (target.action == DeltaAction.FastForward) now = now or Pad.FAST
                            }
                            DeltaTarget.Dpad -> {
                                // Eight even directions round the middle of the drawn pad.
                                val box = placed.place(item.frame)
                                val finger = event.changes.firstOrNull { fingers[it.id] == i }?.position ?: continue
                                val dx = (finger.x - box.cx) / (box.w / 2)
                                val dy = (finger.y - box.cy) / (box.h / 2)
                                val far = hypot(dx, dy)
                                if (far > 0.2f) {
                                    if (dx < -far * 0.38f) now = now or Pad.LEFT
                                    if (dx > far * 0.38f) now = now or Pad.RIGHT
                                    if (dy < -far * 0.38f) now = now or Pad.UP
                                    if (dy > far * 0.38f) now = now or Pad.DOWN
                                }
                            }
                            is DeltaTarget.Stick -> {}
                        }
                    }
                    val first = lean[0] ?: Offset.Zero
                    val second = lean[1] ?: Offset.Zero
                    val newly = (now and held.inv() != 0) || (actions - acting).isNotEmpty()
                    if (newly && Prefs.vibration) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    for (gone in acting - actions) skinAction(game, gone, false)
                    for (came in actions - acting) skinAction(game, came, true)
                    acting = actions
                    held = now
                    Pads.touch(now, first.x, first.y, second.x, second.y)
                    pressed = (fingers.values.filter { it >= 0 } + sticks.values).toSet()
                    leans = sticks.values.associateWith { lean[(layout.items[it].target as DeltaTarget.Stick).index] ?: Offset.Zero }
                }
            }
        } finally {
            Pads.touch(0)
            Pads.point(null)
            pressed = emptySet()
            leans = emptyMap()
        }
    }) {
        art?.let { image ->
            drawImage(image, IntOffset.Zero, IntSize(image.width, image.height), IntOffset(placed.left.toInt(), placed.top.toInt()),
                IntSize(placed.skinW.toInt(), placed.skinH.toInt()), alpha = placed.alpha)
        }
        layout.items.forEachIndexed { i, item ->
            val thumb = item.thumb
            val cap = thumbs[i]
            if (thumb != null && cap != null) {
                val box = placed.place(item.frame)
                val lean = leans[i] ?: Offset.Zero
                val w = thumb.w * placed.scale
                val h = thumb.h * placed.scale
                val x = box.cx + lean.x * box.w / 4 - w / 2
                val y = box.cy + lean.y * box.h / 4 - h / 2
                drawImage(cap, IntOffset.Zero, IntSize(cap.width, cap.height), IntOffset(x.toInt(), y.toInt()), IntSize(w.toInt(), h.toInt()))
            }
            // The skin's own artwork stays in sight under a brief shade while it is held.
            if (i in pressed && item.target !is DeltaTarget.Stick) {
                val box = placed.place(item.hit)
                drawRoundRect(Color.Black.copy(alpha = 0.26f), Offset(box.x, box.y), Size(box.w, box.h), CornerRadius(8 * density))
            }
        }
    }
}
