package com.samgoldsteinm.kestrellab.ui

import android.graphics.Bitmap
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.emulation.Native
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** What a controller holds while the moments are on screen: L, R and the triggers move for as long as they are held. */
object RewindKeys {
    private var buttons = 0
    private var triggers = 0
    /** The triggers that opened rewind don't count until both are let go. */
    private var waiting = false
    var way by mutableIntStateOf(0)
        private set
    /** For the screen: -1 and 1 step, 0 plays on from here. */
    var step: (Int) -> Unit = {}

    fun begin() {
        buttons = 0
        triggers = 0
        waiting = true
        way = 0
    }

    private fun look() {
        val all = buttons or if (waiting) 0 else triggers
        way = when (all) { 1 -> -1; 2 -> 1; else -> 0 }
    }

    private fun trigger(which: Int, down: Boolean) {
        triggers = if (down) triggers or which else triggers and which.inv()
        if (triggers == 0) waiting = false
        // One alone was pressed here, not to open this.
        if (down && triggers == which) waiting = false
        look()
    }

    fun key(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1 -> { buttons = if (down) buttons or 1 else buttons and 2; look() }
            KeyEvent.KEYCODE_BUTTON_R1 -> { buttons = if (down) buttons or 2 else buttons and 1; look() }
            KeyEvent.KEYCODE_BUTTON_L2 -> trigger(1, down)
            KeyEvent.KEYCODE_BUTTON_R2 -> trigger(2, down)
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) step(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) step(1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (down && event.repeatCount == 0) step(0)
            else -> return false
        }
        return true
    }

    /** Triggers that only send how far they are pressed. */
    fun motion(event: MotionEvent) {
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return
        val left = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f
        val right = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
        if (left != (triggers and 1 != 0)) trigger(1, left)
        if (right != (triggers and 2 != 0)) trigger(2, right)
    }
}

/** For the self-test: the moment shown, how many there are, and whether its picture is there. */
object RewindPlace {
    var index = -1
    var count = 0
    var drawn = false
}

private class Reel {
    var back by mutableStateOf<FloatArray?>(null)
    var none by mutableStateOf("")
    var index by mutableIntStateOf(0)
    /** The fingers on the two buttons: -1, 1 or 0. */
    var held by mutableIntStateOf(0)
    val pictures = mutableStateMapOf<Int, ImageBitmap>()
    var shape by mutableStateOf(4f / 3f)
    var going = false

    val count get() = back?.size ?: 0
    val seconds get() = back?.getOrNull(index) ?: 0f
    val span get() = back?.firstOrNull() ?: 0f
    val now get() = count == 0 || index == count - 1

    fun move(by: Int) { if (count > 0) index = (index + by).coerceIn(0, count - 1) }
    fun to(share: Float) {
        val all = back ?: return
        if (all.isEmpty()) return
        val wanted = (1 - share.coerceIn(0f, 1f)) * span
        index = all.indices.minBy { abs(all[it] - wanted) }
    }
    fun play() {
        if (going) return
        if (now) return Session.resume()
        going = true
        Session.goBack(index)
    }
}

/** The paused game with its last moments under it: go back to one and play on from there. */
@Composable
fun RewindView(game: Game) {
    val reel = remember { Reel() }
    BackHandler { Session.resume() }
    LaunchedEffect(Unit) {
        RewindKeys.begin()
        RewindKeys.step = { if (it == 0) reel.play() else reel.move(it) }
        val found = Session.moments()
        reel.none = found.none
        reel.index = max(0, found.back.size - 1)
        reel.back = found.back
        RewindPlace.count = found.back.size
        // The pictures around the one shown, the nearest first; ones far away are let go.
        snapshotFlow { reel.index }.collectLatest { at ->
            RewindPlace.index = at
            RewindPlace.drawn = reel.pictures.containsKey(at)
            reel.pictures.keys.filter { abs(it - at) > 30 }.forEach { reel.pictures.remove(it) }
            for (distance in 0..14) for (index in setOf(at - distance, at + distance)) {
                if (index !in 0 until reel.count || reel.pictures.containsKey(index)) continue
                val picture = withContext(Dispatchers.IO) { Native.momentPicture(index)?.takeIf { it.size > 3 }?.let { it[2] / 10000f to Bitmap.createBitmap(it, 3, it[0], it[0], it[1], Bitmap.Config.ARGB_8888).asImageBitmap() } }
                if (picture != null) {
                    reel.shape = picture.first.coerceIn(0.3f, 4f)
                    reel.pictures[index] = picture.second
                    if (index == at) RewindPlace.drawn = true
                }
            }
        }
    }
    // Eight moments a second at first, then up to forty.
    val way = if (reel.held != 0) reel.held else RewindKeys.way
    LaunchedEffect(way) {
        if (way == 0) return@LaunchedEffect
        reel.move(way)
        val began = withFrameNanos { it }
        var last = began
        var carried = 0f
        while (true) {
            val time = withFrameNanos { it }
            carried += min(8 + (time - began) / 1e9f * 22, 40f) * (time - last) / 1e9f
            last = time
            val whole = carried.toInt()
            if (whole > 0) { carried -= whole; reel.move(way * whole) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clickable(null, null) {}.background(colours.graphite)
        .background(Brush.linearGradient(listOf(colours.violet.copy(alpha = 0.2f), Color.Transparent, colours.u.copy(alpha = 0.1f))))
        .windowInsetsPadding(WindowInsets.displayCutout)) {
        if (maxWidth > maxHeight && maxHeight < 520.dp) Row(Modifier.fillMaxSize()) {
            Shown(reel, Modifier.weight(1f).fillMaxHeight())
            Transport(game, reel, Modifier.weight(1f).fillMaxHeight())
        } else Column(Modifier.fillMaxSize()) {
            Shown(reel, Modifier.weight(1f).fillMaxWidth())
            Transport(game, reel, Modifier.fillMaxWidth().padding(bottom = 24.dp))
        }
    }
}

@Composable
private fun Shown(reel: Reel, modifier: Modifier) {
    Box(modifier.padding(20.dp), Alignment.Center) {
        if (reel.count == 0) {
            if (reel.back != null) Txt(reel.none, 16f, weight = 600)
            return@Box
        }
        val shape = RoundedCornerShape(12.dp)
        Canvas(Modifier.aspectRatio(reel.shape).clip(shape).border(1.dp, Color.White.copy(alpha = 0.19f), shape)) {
            reel.pictures[reel.index]?.let { drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None) }
        }
    }
}

@Composable
private fun Transport(game: Game, reel: Reel, modifier: Modifier) {
    Column(modifier, Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
            Icon(Icons.Rounded.FastRewind, null, Modifier.size(22.dp), colours.v)
            Txt("Rewind", 22f, weight = 800)
            Txt(game.title, 13f, Modifier.weight(1f), weight = 600, colour = Wafer.copy(alpha = 0.6f), lines = 1)
            Txt(if (reel.now) "Now" else String.format(Locale.US, "−%.1f s", reel.seconds), 17f, weight = 800, colour = colours.v, lines = 1)
        }
        if (reel.count > 0) {
            Strip(reel)
            Ruler(reel, Modifier.padding(horizontal = 24.dp))
        }
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            if (reel.count > 1) {
                Hold(reel, Icons.Rounded.FastRewind, "Hold to rewind", -1)
                Hold(reel, Icons.Rounded.FastForward, "Hold to go forward", 1)
            }
            Row(Modifier.weight(1f).tap(22.dp, reachable = false) { reel.play() }.raised(22.dp, 8.dp).height(46.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp), Color.White)
                Txt(if (reel.now) "Resume" else "Play from here", 15f, weight = 800, lines = 1)
            }
            Box(Modifier.tap(22.dp, reachable = false) { Session.closeRewind() }.padding(horizontal = 12.dp, vertical = 12.dp)) { Txt("Menu", 14f, weight = 700, lines = 1) }
        }
    }
}

@Composable
private fun Hold(reel: Reel, icon: ImageVector, label: String, way: Int) {
    Box(Modifier.size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = if (reel.held == way) 0.24f else 0.1f)).pointerInput(way) {
        awaitEachGesture {
            awaitFirstDown()
            reel.held = way
            try { waitForUpOrCancellation() } finally { reel.held = 0 }
        }
    }, Alignment.Center) { Icon(icon, label, Modifier.size(20.dp), Color.White) }
}

/** The moments side by side with the chosen one in the middle. Drag it, or tap one. */
@Composable
private fun Strip(reel: Reel) {
    val edge = colours.v
    BoxWithConstraints(Modifier.fillMaxWidth().height(if (reel.shape < 1) 110.dp else 92.dp).clipToBounds()) {
        val height = constraints.maxHeight.toFloat()
        val width = constraints.maxWidth.toFloat()
        val card = height * 0.9f * reel.shape.coerceIn(0.7f, 1.9f)
        val stride = card + height * 0.08f
        // The whole strip when it fits; otherwise both ends stop at the edges.
        fun first(): Float {
            val total = (reel.count - 1) * stride + card
            return if (total <= width) (width - total + card) / 2 else (width / 2 - reel.index * stride).coerceIn(width - total + card / 2, card / 2)
        }
        Canvas(Modifier.fillMaxSize().pointerInput(reel.count, stride, width) {
            detectTapGestures { reel.index = ((it.x - first()) / stride).roundToInt().coerceIn(0, reel.count - 1) }
        }.pointerInput(reel.count, stride) {
            var carried = 0f
            detectHorizontalDragGestures(onDragStart = { carried = 0f }) { change, by ->
                change.consume()
                carried -= by / stride
                val whole = carried.toInt()
                if (whole != 0) { carried -= whole; reel.move(whole) }
            }
        }) {
            val start = first()
            val from = max(0, ceil((-card / 2 - start) / stride).toInt())
            val to = min(reel.count - 1, floor((width + card / 2 - start) / stride).toInt())
            val round = CornerRadius(7.dp.toPx())
            for (index in from..to) {
                val chosen = index == reel.index
                val tall = if (chosen) height * 0.96f else height * 0.8f
                val wide = card * tall / (height * 0.96f)
                val at = Offset(start + index * stride - wide / 2, (height - tall) / 2)
                drawRoundRect(Color.White.copy(alpha = 0.08f), at, Size(wide, tall), round)
                reel.pictures[index]?.let {
                    drawImage(it, dstOffset = IntOffset(at.x.roundToInt(), at.y.roundToInt()), dstSize = IntSize(wide.roundToInt(), tall.roundToInt()),
                        alpha = if (chosen) 1f else 0.55f, filterQuality = FilterQuality.Low)
                }
                if (chosen) drawRoundRect(edge, at, Size(wide, tall), round, Stroke(3.dp.toPx()))
            }
        }
    }
}

/** All of it at once: one sweep of a finger crosses every moment. */
@Composable
private fun Ruler(reel: Reel, modifier: Modifier) {
    val brand = colours.v
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(30.dp).pointerInput(reel.count) {
            awaitEachGesture {
                val down = awaitFirstDown()
                reel.to(down.position.x / size.width)
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    reel.to(change.position.x / size.width)
                    change.consume()
                }
            }
        }) {
            val at = if (reel.now || reel.span <= 0f) 1f else 1 - reel.seconds / reel.span
            val middle = size.height / 2
            val thick = 4.dp.toPx()
            drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(0f, middle - thick / 2), Size(size.width, thick), CornerRadius(thick))
            drawRoundRect(brand, Offset(0f, middle - thick / 2), Size(size.width * at, thick), CornerRadius(thick))
            drawCircle(Color.White, 7.dp.toPx(), Offset((size.width * at).coerceIn(7.dp.toPx(), size.width - 7.dp.toPx()), middle))
        }
        Row {
            Txt(String.format(Locale.US, if (reel.span < 1) "−%.1f s" else "−%.0f s", reel.span), 11f, weight = 600, colour = Wafer.copy(alpha = 0.7f))
            Spacer(Modifier.weight(1f))
            Txt("Now", 11f, weight = 600, colour = Wafer.copy(alpha = 0.7f))
        }
    }
}
