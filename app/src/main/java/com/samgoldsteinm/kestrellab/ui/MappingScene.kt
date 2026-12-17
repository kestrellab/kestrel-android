package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.emulation.Mapping
import com.samgoldsteinm.kestrellab.emulation.Mappings
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.PadSource
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The 3D mapping, as the iPhone's MappingSceneView: the console's own controller and a modern one, drawn in depth. Drag to
 * turn them, pinch to zoom. Tap a button on the modern controller, then the console's button it should press. Each button
 * is also a place a controller's d-pad reaches and TalkBack names, so it works without touch; the pills turn the view.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MappingScene(mapping: Mapping) {
    val system = mapping.system
    val names = remember(system) { consoleButtons(system).toMap() + mapOf(0 to "Nothing", Pad.FAST to "Fast", Pad.REPLAY to "Replay") }
    var chosen by remember(mapping.id) { mutableStateOf<PadSource?>(null) }
    var yaw by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(DEFAULT_PITCH) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val p = colours
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Upright on a phone the two lie one behind the other; with room, side by side as on the iPhone.
            val stacked = maxWidth < 480.dp
            val scene = remember(system, stacked) { MapScene.build(system, stacked) }
            val height = if (stacked) min(maxWidth.value * 1.25f, 540f).dp else min(maxWidth.value * 0.5f, 340f).dp
            val density = LocalDensity.current
            val measurer = rememberTextMeasurer(64)
            val small = TextStyle(fontFamily = Rounded, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Box(Modifier.fillMaxWidth().height(height).onSizeChanged { size = it }.pointerInput(Unit) {
                detectTransformGestures { _, pan, change, _ ->
                    yaw += pan.x / 220f
                    pitch = (pitch + pan.y / 220f).coerceIn(0.05f, 1.45f)
                    zoom = (zoom * change).coerceIn(0.6f, 2.4f)
                }
            }) {
                val lit = chosen?.let { mapping.job(it) }
                Canvas(Modifier.fillMaxSize()) {
                    val view = MapView(yaw, pitch, zoom, this.size.width, this.size.height, stacked)
                    scene.draw(this, view) { tag ->
                        when {
                            tag.source != null && tag.source == chosen -> p.v
                            tag.target != null && tag.target == lit && lit != 0 -> p.v
                            else -> null
                        }
                    }
                    for (button in scene.buttons) {
                        val at = view.project(button.top) ?: continue
                        val words = if (button.tag.source != null) names[mapping.job(button.tag.source)] ?: "?" else button.name
                        val text = measurer.measure(words, small)
                        drawText(text, topLeft = Offset(at.x - text.size.width / 2f, at.y - text.size.height - 4 * density.density))
                    }
                }
                // The buttons as things to press: by a finger, a controller's d-pad and A, or TalkBack.
                for (button in scene.buttons) {
                    val source = button.tag.source
                    val target = button.tag.target
                    val label = if (source != null) "${source.label}: ${names[mapping.job(source)] ?: "?"}" else "${button.name} on the ${system.label} controller"
                    // As big as a finger, but never over a neighbour: the modern controller's face buttons lie close together.
                    fun Density.side(view: MapView, at: Offset): Int {
                        val nearest = scene.buttons.filter { it !== button }.mapNotNull { view.project(it.centre) }.minOfOrNull { (it - at).getDistance() }
                        return min(36.dp.toPx(), (nearest ?: Float.MAX_VALUE) * 0.95f).coerceAtLeast(10.dp.toPx()).roundToInt()
                    }
                    Box(Modifier.layout { measurable, _ ->
                        val view = MapView(yaw, pitch, zoom, size.width.toFloat(), size.height.toFloat(), stacked)
                        val at = view.project(button.centre)
                        val side = if (at == null) 0 else side(view, at)
                        val placeable = measurable.measure(Constraints.fixed(side, side))
                        layout(side, side) { placeable.place(0, 0) }
                    }.offset {
                        val view = MapView(yaw, pitch, zoom, size.width.toFloat(), size.height.toFloat(), stacked)
                        val at = view.project(button.centre) ?: return@offset IntOffset(-999, -999)
                        val half = side(view, at) / 2
                        IntOffset(at.x.roundToInt() - half, at.y.roundToInt() - half)
                    }.tap(18.dp, label = label, hint = if (source != null) "Choose it" else if (chosen != null) "Give it to ${chosen?.label}" else null) {
                        if (source != null) chosen = if (chosen == source) null else source
                        else if (target != null) chosen?.let { Mappings.update(mapping.copy(jobs = mapping.jobs + (it to target))) }
                    })
                }
            }
        }
        Txt(chosen?.let { "${it.label} presses ${names[mapping.job(it)] ?: "?"}. Tap the ${system.label} button it should press." }
            ?: "Tap a button on the modern controller, then the ${system.label} button it should press. Drag to turn, pinch to zoom.",
            13f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Turn left") { yaw -= 0.35f }
            Pill("Turn right") { yaw += 0.35f }
            Pill("Front view") { yaw = 0f; pitch = DEFAULT_PITCH; zoom = 1f }
            chosen?.let { source -> Pill("Does nothing") { Mappings.update(mapping.copy(jobs = mapping.jobs + (source to 0))) } }
        }
    }
}

private const val DEFAULT_PITCH = 0.72f

/** Which of the two a button is on, and what it is there. */
private data class MapTag(val source: PadSource? = null, val target: Int? = null)

private class MapFace(val points: Array<FloatArray>, val normal: FloatArray, val colour: Color, val tag: MapTag?)

private class MapButton(val tag: MapTag, val name: String, val centre: FloatArray, val top: FloatArray)

/** How the scene is seen: turned about the upright, tipped toward the viewer, and fitted to the canvas. */
private class MapView(yaw: Float, pitch: Float, zoom: Float, val width: Float, val height: Float, stacked: Boolean) {
    private val cy = cos(yaw); private val sy = sin(yaw)
    private val cp = cos(pitch); private val sp = sin(pitch)
    private val scale = (if (stacked) min(width / 5.4f, height / 8.6f) else min(width / 11f, height / 5.4f)) * zoom * DISTANCE

    /** A direction turned as the scene is: x right, y up, z toward the viewer. */
    fun turn(v: FloatArray): FloatArray {
        val x = v[0] * cy + v[2] * sy
        val z = -v[0] * sy + v[2] * cy
        return floatArrayOf(x, v[1] * cp - z * sp, v[1] * sp + z * cp)
    }

    fun place(v: FloatArray): Offset? {
        val t = turn(v)
        val depth = DISTANCE - t[2]
        if (depth < 0.5f) return null
        return Offset(width / 2 + t[0] * scale / depth, height / 2 - t[1] * scale / depth)
    }

    fun project(v: FloatArray) = place(v)

    companion object { const val DISTANCE = 14f }
}

private class MapScene(val faces: List<MapFace>, val buttons: List<MapButton>) {
    private val path = Path()

    fun draw(scope: DrawScope, view: MapView, lit: (MapTag) -> Color?) {
        // Nearest last, each face lit by one light from above, front and left.
        val seen = ArrayList<Pair<Float, MapFace>>(faces.size)
        for (face in faces) {
            val n = view.turn(face.normal)
            if (n[2] <= 0.01f) continue
            var depth = 0f
            for (point in face.points) depth += view.turn(point)[2]
            seen += depth / face.points.size to face
        }
        seen.sortBy { it.first }
        for ((_, face) in seen) {
            val n = view.turn(face.normal)
            val light = max(0f, n[0] * -0.35f + n[1] * 0.75f + n[2] * 0.56f)
            val shade = 0.42f + 0.58f * light
            val base = face.tag?.let(lit) ?: face.colour
            path.reset()
            var first = true
            for (point in face.points) {
                val at = view.place(point) ?: return
                if (first) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
                first = false
            }
            path.close()
            scope.drawPath(path, Color(base.red * shade, base.green * shade, base.blue * shade, 1f))
        }
    }

    /** The console's controller and the modern one, in the iPhone's places and colours. */
    private class MapBuilder {
        val faces = mutableListOf<MapFace>()
        val buttons = mutableListOf<MapButton>()
        var shift = floatArrayOf(0f, 0f, 0f)

        private fun turned(v: FloatArray, tilt: FloatArray): FloatArray {
            var x = v[0]; var y = v[1]; var z = v[2]
            if (tilt[0] != 0f) { val c = cos(tilt[0]); val s = sin(tilt[0]); val ny = y * c - z * s; z = y * s + z * c; y = ny }
            if (tilt[1] != 0f) { val c = cos(tilt[1]); val s = sin(tilt[1]); val nx = x * c + z * s; z = -x * s + z * c; x = nx }
            if (tilt[2] != 0f) { val c = cos(tilt[2]); val s = sin(tilt[2]); val nx = x * c - y * s; y = x * s + y * c; x = nx }
            return floatArrayOf(x, y, z)
        }

        private fun add(points: List<FloatArray>, normal: FloatArray, at: FloatArray, tilt: FloatArray, colour: Color, tag: MapTag?) {
            faces += MapFace(points.map { turned(it, tilt).let { p -> floatArrayOf(p[0] + at[0] + shift[0], p[1] + at[1] + shift[1], p[2] + at[2] + shift[2]) } }.toTypedArray(),
                turned(normal, tilt), colour, tag)
        }

        fun box(w: Float, h: Float, d: Float, colour: Color, at: FloatArray, tilt: FloatArray = ZERO, tag: MapTag? = null) {
            val x = w / 2; val y = h / 2; val z = d / 2
            fun v(a: Float, b: Float, c: Float) = floatArrayOf(a, b, c)
            add(listOf(v(-x, y, -z), v(x, y, -z), v(x, y, z), v(-x, y, z)), v(0f, 1f, 0f), at, tilt, colour, tag)
            add(listOf(v(-x, -y, z), v(x, -y, z), v(x, -y, -z), v(-x, -y, -z)), v(0f, -1f, 0f), at, tilt, colour, tag)
            add(listOf(v(-x, -y, z), v(-x, y, z), v(x, y, z), v(x, -y, z)), v(0f, 0f, 1f), at, tilt, colour, tag)
            add(listOf(v(x, -y, -z), v(x, y, -z), v(-x, y, -z), v(-x, -y, -z)), v(0f, 0f, -1f), at, tilt, colour, tag)
            add(listOf(v(x, -y, z), v(x, y, z), v(x, y, -z), v(x, -y, -z)), v(1f, 0f, 0f), at, tilt, colour, tag)
            add(listOf(v(-x, -y, -z), v(-x, y, -z), v(-x, y, z), v(-x, -y, z)), v(-1f, 0f, 0f), at, tilt, colour, tag)
        }

        /** Upright: its axis along y. Tipped a quarter turn about x, it lies along z, as the iPhone's handles do. */
        fun cylinder(r: Float, h: Float, colour: Color, at: FloatArray, tilt: FloatArray = ZERO, tag: MapTag? = null, sides: Int = 18) {
            val ring = (0 until sides).map { val a = (2 * Math.PI * it / sides).toFloat(); cos(a) * r to sin(a) * r }
            add(ring.map { (x, z) -> floatArrayOf(x, h / 2, -z) }, floatArrayOf(0f, 1f, 0f), at, tilt, colour, tag)
            add(ring.map { (x, z) -> floatArrayOf(x, -h / 2, z) }, floatArrayOf(0f, -1f, 0f), at, tilt, colour, tag)
            for (i in 0 until sides) {
                val (x1, z1) = ring[i]; val (x2, z2) = ring[(i + 1) % sides]
                val a = (2 * Math.PI * (i + 0.5) / sides).toFloat()
                add(listOf(floatArrayOf(x1, -h / 2, z1), floatArrayOf(x1, h / 2, z1), floatArrayOf(x2, h / 2, z2), floatArrayOf(x2, -h / 2, z2)),
                    floatArrayOf(cos(a), 0f, sin(a)), at, tilt, colour, tag)
            }
        }

        fun button(tag: MapTag, name: String, r: Float, at: FloatArray, colour: Color, h: Float = 0.14f) {
            cylinder(r, h, colour, at, tag = tag, sides = 14)
            val centre = floatArrayOf(at[0] + shift[0], at[1] + shift[1] + h / 2, at[2] + shift[2])
            buttons += MapButton(tag, name, centre, floatArrayOf(centre[0], centre[1] + 0.05f, centre[2] - r))
        }

        fun bar(tag: MapTag, name: String, w: Float, at: FloatArray, colour: Color) {
            box(w, 0.16f, 0.32f, colour, at, tag = tag)
            val centre = floatArrayOf(at[0] + shift[0], at[1] + shift[1] + 0.08f, at[2] + shift[2])
            buttons += MapButton(tag, name, centre, floatArrayOf(centre[0], centre[1] + 0.05f, centre[2] - 0.16f))
        }
    }

    companion object {
        private val ZERO = floatArrayOf(0f, 0f, 0f)
        private const val HALF = 1.5707964f
        private val PLAIN = Color(0xFFD1D1D1)
        private fun rgb(hex: Long) = Color(0xFF000000 or hex)
        private fun v(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

        private enum class Shape { PlayStation, SuperNintendo, Nintendo, Handheld, Nintendo64, GameCube, WiiRemote, Genesis }

        private fun shape(system: GameSystem) = when (system) {
            GameSystem.Ps1, GameSystem.Ps2, GameSystem.Xbox -> Shape.PlayStation
            GameSystem.Snes, GameSystem.VirtualBoy, GameSystem.SuperGrafx, GameSystem.Uzebox -> Shape.SuperNintendo
            GameSystem.Atari2600, GameSystem.Nes, GameSystem.Sg1000, GameSystem.MasterSystem, GameSystem.PcEngine, GameSystem.Intellivision,
            GameSystem.ColecoVision, GameSystem.Atari5200, GameSystem.Atari7800, GameSystem.Msx, GameSystem.ChannelF, GameSystem.Odyssey2,
            GameSystem.Vectrex, GameSystem.SuperCassetteVision, GameSystem.CreatiVision, GameSystem.MyVision -> Shape.Nintendo
            GameSystem.N64 -> Shape.Nintendo64
            GameSystem.GameCube, GameSystem.Dreamcast -> Shape.GameCube
            GameSystem.Wii, GameSystem.WiiU -> Shape.WiiRemote
            GameSystem.Genesis, GameSystem.SegaCd, GameSystem.Saturn, GameSystem.Jaguar, GameSystem.Arcade, GameSystem.NeoGeo, GameSystem.NeoGeoCd,
            GameSystem.Naomi, GameSystem.Atomiswave -> Shape.Genesis
            else -> Shape.Handheld
        }

        fun build(system: GameSystem, stacked: Boolean): MapScene {
            val b = MapBuilder()
            b.shift = if (stacked) v(0f, 0f, 1.9f) else v(2.5f, 0f, 0f)
            modern(b)
            b.shift = if (stacked) v(0f, 0f, -1.9f) else v(-2.5f, 0f, 0f)
            original(b, system)
            return MapScene(b.faces, b.buttons)
        }

        private fun modern(b: MapBuilder) {
            val dark = Color(0xFF292929)
            b.box(4.2f, 0.5f, 2.2f, dark, v(0f, 0f, 0f))
            for (side in listOf(-1f, 1f)) b.cylinder(0.5f, 2.4f, dark, v(side * 1.75f, -0.08f, 0.9f), floatArrayOf(HALF, 0f, 0f))
            // The d-pad and sticks keep their jobs: shown, not chosen.
            b.box(0.9f, 0.12f, 0.28f, Color(0xFF666666), v(-1.35f, 0.3f, -0.25f))
            b.box(0.28f, 0.12f, 0.9f, Color(0xFF666666), v(-1.35f, 0.3f, -0.25f))
            val places = listOf(PadSource.South to v(1.35f, 0.3f, 0.1f), PadSource.East to v(1.72f, 0.3f, -0.25f), PadSource.West to v(0.98f, 0.3f, -0.25f),
                PadSource.North to v(1.35f, 0.3f, -0.6f))
            for ((source, at) in places) b.button(MapTag(source = source), source.label, 0.2f, at, PLAIN)
            b.button(MapTag(source = PadSource.L3), PadSource.L3.label, 0.3f, v(-0.6f, 0.36f, 0.5f), PLAIN, 0.3f)
            b.button(MapTag(source = PadSource.R3), PadSource.R3.label, 0.3f, v(0.6f, 0.36f, 0.5f), PLAIN, 0.3f)
            b.button(MapTag(source = PadSource.Select), PadSource.Select.label, 0.13f, v(0f, 0.3f, -0.45f), PLAIN)
            for ((source, at) in listOf(PadSource.L1 to v(-1.4f, 0.2f, -1.12f), PadSource.R1 to v(1.4f, 0.2f, -1.12f),
                    PadSource.L2 to v(-1.4f, -0.12f, -1.3f), PadSource.R2 to v(1.4f, -0.12f, -1.3f)))
                b.bar(MapTag(source = source), source.label, 1f, at, PLAIN)
        }

        private fun original(b: MapBuilder, system: GameSystem) {
            val shape = shape(system)
            val all = consoleButtons(system)
            fun entry(bit: Int) = all.firstOrNull { it.first == bit }
            val done = mutableSetOf<Int>()
            val colours = mutableMapOf<Int, Color>()
            fun place(bit: Int, r: Float, at: FloatArray, h: Float = 0.14f) {
                val (button, name) = entry(bit) ?: return
                if (!done.add(button)) return
                b.button(MapTag(target = button), name, r, at, colours[button] ?: PLAIN, h)
            }
            fun bar(bit: Int, w: Float, at: FloatArray) {
                val (button, name) = entry(bit) ?: return
                if (!done.add(button)) return
                b.bar(MapTag(target = button), name, w, at, colours[button] ?: PLAIN)
            }
            var face = v(1.3f, 0.3f, -0.1f)
            var pad = v(-1.3f, 0.3f, -0.1f)
            var spread = 0.36f
            when (shape) {
                Shape.PlayStation -> {
                    val grey = rgb(0x2A2A30)
                    b.box(3.5f, 0.5f, 1.6f, grey, v(0f, 0f, -0.2f))
                    for (side in listOf(-1f, 1f)) {
                        b.cylinder(0.42f, 2.5f, grey, v(side * 1.5f, -0.1f, 0.75f), floatArrayOf(HALF, 0f, side * 0.22f))
                        b.cylinder(0.78f, 0.5f, grey, v(side * 1.3f, 0.02f, -0.1f))
                    }
                    colours += mapOf(Pad.X to rgb(0x3FBF9F), Pad.A to rgb(0xE8505B), Pad.B to rgb(0x6C8CFF), Pad.Y to rgb(0xE08FD0))
                }
                Shape.SuperNintendo -> {
                    val grey = rgb(0xC9C9CF)
                    b.box(2.6f, 0.45f, 1.5f, grey, v(0f, 0f, -0.1f))
                    for (side in listOf(-1f, 1f)) b.cylinder(0.95f, 0.45f, grey, v(side * 1.3f, 0f, -0.1f))
                    colours += mapOf(Pad.A to rgb(0xD8343C), Pad.B to rgb(0xE9C63A), Pad.X to rgb(0x3C61C8), Pad.Y to rgb(0x2F9A57))
                }
                Shape.Nintendo -> {
                    b.box(3.8f, 0.4f, 1.7f, rgb(0xBFBFC2), v(0f, 0f, 0f))
                    b.box(3.5f, 0.42f, 1.1f, rgb(0x1E1E22), v(0f, 0.01f, 0.15f))
                    face = v(1.25f, 0.26f, 0.25f); pad = v(-1.25f, 0.26f, 0.15f)
                    colours += mapOf(Pad.A to rgb(0xD0282E), Pad.B to rgb(0xD0282E))
                }
                Shape.Handheld -> {
                    b.box(4.2f, 0.45f, 2f, system.colour, v(0f, 0f, 0f))
                    b.box(1.7f, 0.46f, 1.2f, rgb(0x0C0E14), v(0f, 0.01f, -0.15f))
                    face = v(1.5f, 0.28f, -0.1f); pad = v(-1.5f, 0.28f, -0.1f)
                    spread = 0.3f
                }
                Shape.Nintendo64 -> {
                    val grey = rgb(0x9B9BA1)
                    b.box(3.8f, 0.5f, 1.3f, grey, v(0f, 0f, -0.35f))
                    for (x in listOf(-1.5f, 0f, 1.5f)) b.cylinder(0.42f, 2.3f, grey, v(x, -0.1f, 0.55f), floatArrayOf(HALF, 0f, 0f))
                    b.cylinder(0.2f, 0.36f, rgb(0x6A6A70), v(0f, 0.36f, 0.2f))
                    colours += mapOf(Pad.A to rgb(0x2D62D8), Pad.B to rgb(0x2FA05A), Pad.START to rgb(0xD8343C))
                }
                Shape.GameCube -> {
                    val indigo = rgb(0x5B4BB0)
                    b.box(3.4f, 0.5f, 1.4f, indigo, v(0f, 0f, -0.3f))
                    for (side in listOf(-1f, 1f)) b.cylinder(0.5f, 2.3f, indigo, v(side * 1.45f, -0.1f, 0.45f), floatArrayOf(HALF, 0f, side * 0.12f))
                    b.cylinder(0.3f, 0.34f, rgb(0xD9D9DE), v(-1.4f, 0.36f, -0.3f))
                    b.cylinder(0.24f, 0.34f, rgb(0xE6C23A), v(0.6f, 0.36f, 0.5f))
                    pad = v(-0.6f, 0.3f, 0.5f); face = v(1.4f, 0.3f, -0.3f)
                    colours += mapOf(Pad.A to rgb(0x28A57A), Pad.B to rgb(0xD8343C), Pad.R to rgb(0x6E5BD0))
                }
                Shape.WiiRemote -> {
                    val white = rgb(0xF2F2F4)
                    b.box(1.1f, 0.5f, 3.6f, white, v(0.9f, 0f, 0f))
                    b.cylinder(0.5f, 1.9f, white, v(-1.2f, 0f, 0.2f), floatArrayOf(HALF, 0f, 0f))
                    b.cylinder(0.26f, 0.36f, rgb(0xC9C9CF), v(-1.2f, 0.4f, -0.25f))
                    pad = v(0.9f, 0.3f, -1.25f)
                }
                Shape.Genesis -> {
                    val black = rgb(0x16161A)
                    b.box(2.6f, 0.45f, 1.5f, black, v(0f, 0f, -0.15f))
                    for (side in listOf(-1f, 1f)) b.cylinder(1f, 0.45f, black, v(side * 1.25f, 0f, 0.05f))
                    pad = v(-1.3f, 0.3f, 0.05f); face = v(1.25f, 0.3f, 0.05f)
                }
            }
            // The d-pad keeps its job: shown, not chosen.
            val cross = if (shape == Shape.WiiRemote) rgb(0xD0D0D6) else rgb(0x101014)
            b.box(0.7f, 0.12f, 0.22f, cross, pad)
            b.box(0.22f, 0.12f, 0.7f, cross, pad)

            if (shape == Shape.WiiRemote) {
                // The Remote from top to bottom: A, minus and plus, 1 and 2; B underneath; C and Z on the Nunchuk.
                place(Pad.A, 0.26f, v(0.9f, 0.3f, -0.55f)); place(Pad.L, 0.11f, v(0.6f, 0.3f, 0.1f)); place(Pad.R, 0.11f, v(1.2f, 0.3f, 0.1f))
                place(Pad.START, 0.17f, v(0.9f, 0.3f, 0.9f)); place(Pad.SELECT, 0.17f, v(0.9f, 0.3f, 1.35f))
                place(Pad.B, 0.24f, v(0.9f, -0.3f, -0.9f)); place(Pad.X, 0.16f, v(-1.2f, 0.2f, -0.85f)); place(Pad.Y, 0.22f, v(-1.2f, -0.15f, -0.85f))
                place(Pad.R2, 0.18f, v(1.9f, 0.3f, -1.3f)); place(Pad.L2, 0.18f, v(-2.1f, 0.3f, 0.2f))
            } else {
                // Four face buttons make the usual diamond (libretro A is the right one, B the bottom); two sit side by side; six are two rows of three.
                val diamond = mapOf(Pad.A to (1f to 0f), Pad.B to (0f to 1f), Pad.X to (0f to -1f), Pad.Y to (-1f to 0f))
                val faces = all.filter { it.first in diamond }
                when {
                    shape == Shape.GameCube -> for ((bit, dx, dz, r) in listOf(MapQuad(Pad.A, 0f, 0f, 0.3f), MapQuad(Pad.B, -0.5f, 0.3f, 0.16f), MapQuad(Pad.X, 0.5f, -0.1f, 0.17f), MapQuad(Pad.Y, 0f, -0.5f, 0.17f)))
                        place(bit, r, v(face[0] + dx, face[1], face[2] + dz))
                    shape == Shape.Genesis -> {
                        val rows = if (system == GameSystem.Saturn) listOf(listOf(Pad.B, Pad.A, Pad.R), listOf(Pad.Y, Pad.X, Pad.L)) else listOf(listOf(Pad.Y, Pad.B, Pad.A), listOf(Pad.L, Pad.X, Pad.R))
                        rows.forEachIndexed { row, bits -> bits.forEachIndexed { column, bit ->
                            place(bit, if (row == 0) 0.18f else 0.14f, v(face[0] - 0.42f + column * 0.42f, face[1], face[2] + 0.25f - row * 0.45f - column * 0.08f))
                        } }
                    }
                    faces.size == 4 -> for ((bit, _) in faces) { val (dx, dz) = diamond.getValue(bit); place(bit, 0.19f, v(face[0] + dx * spread, face[1], face[2] + dz * spread)) }
                    else -> {
                        place(Pad.B, 0.2f, v(face[0] - 0.28f, face[1], face[2] + 0.12f))
                        place(Pad.A, 0.2f, v(face[0] + 0.28f, face[1], face[2] - if (shape == Shape.Nintendo) -0.12f else 0.12f))
                    }
                }
                // Start and Select in the middle.
                val middle = (if (shape == Shape.Nintendo64) listOf(Pad.START) else listOf(Pad.SELECT, Pad.START)).filter { entry(it) != null }
                val z = when (shape) { Shape.Handheld -> 0.75f; Shape.Nintendo64 -> -0.45f; Shape.GameCube -> -0.3f; else -> 0.1f }
                middle.forEachIndexed { index, bit -> bar(bit, 0.42f, v(if (middle.size == 1) 0f else -0.3f + index * 0.6f, if (shape == Shape.PlayStation) 0.28f else 0.26f, z)) }
                // Stick presses are the sticks themselves.
                place(Pad.L3, 0.3f, v(-0.62f, 0.36f, 0.5f), 0.3f)
                place(Pad.R3, 0.3f, v(0.62f, 0.36f, 0.5f), 0.3f)
                // Shoulder buttons along the top edge, the second pair behind and below the first.
                for (bit in listOf(Pad.L, Pad.R, Pad.L2, Pad.R2)) {
                    if (entry(bit) == null || bit in done) continue
                    val left = bit == Pad.L || bit == Pad.L2
                    var back = bit == Pad.L2 || bit == Pad.R2
                    var x = if (left) -1.3f else 1.3f
                    var zz = if (shape == Shape.Handheld) -1.02f else -1f
                    if (shape == Shape.Nintendo64 && bit == Pad.L2) { x = 0f; zz = 0.3f; back = true }
                    else if (shape == Shape.GameCube && bit == Pad.R) { x = 1.3f; zz = -0.85f; back = false }
                    bar(bit, if (bit == Pad.L2 && shape == Shape.Nintendo64) 0.5f else 0.95f,
                        v(x, if (back) -0.14f else 0.18f, if (back && shape != Shape.Nintendo64) zz - 0.16f else zz))
                }
            }
            // Anything else the console has (keypads, extra keys), in a row along the front.
            val rest = all.filter { it.first !in done && it.first and (Pad.UP or Pad.DOWN or Pad.LEFT or Pad.RIGHT) == 0 }
            rest.forEachIndexed { index, (bit, _) -> place(bit, 0.13f, v(-1.4f + (index % 8) * 0.4f, 0.3f, 0.95f + (index / 8) * 0.35f)) }
        }

        private data class MapQuad(val bit: Int, val dx: Float, val dz: Float, val r: Float)
    }
}
