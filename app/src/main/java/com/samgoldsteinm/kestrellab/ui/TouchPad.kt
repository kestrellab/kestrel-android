package com.samgoldsteinm.kestrellab.ui

import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.Shadow
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.ArcadeSets
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlin.math.abs
import kotlin.math.hypot

/** One touch button, in pixels. A pill is three times as wide as it is tall. */
class TouchKey(val button: Int, val label: String, val x: Float, val y: Float, val r: Float, val pill: Boolean = false,
               /** A console skin's key: exactly this area, matching its drawing. */ val box: androidx.compose.ui.geometry.Rect? = null,
               /** A GameCube bean, in pixels, and how far past its edge it still feels a finger. */ val bean: SkinBean? = null, val slack: Float = 0f,
               /** A circle this key never feels, so neighbours hugging a bigger button don't press with it. */
               val except: Offset? = null, val exceptR: Float = 0f) {
    fun holds(at: Offset) = (except == null || hypot(at.x - except.x, at.y - except.y) >= exceptR) && holdsHere(at)
    private fun holdsHere(at: Offset) = if (bean != null) bean.distance(at.x, at.y) < bean.thickness / 2 + slack else if (box != null) box.contains(at) else if (pill) abs(at.x - x) < r * 2.1f && abs(at.y - y) < r * 1.7f else hypot(at.x - x, at.y - y) < r * 1.32f
}

/** The thumb stick. A thumb that starts on it keeps it, however far it slides. */
class TouchStick(val x: Float, val y: Float, val r: Float) {
    fun holds(at: Offset) = hypot(at.x - x, at.y - y) < r * 1.35f
    fun lean(at: Offset): Offset {
        val lean = Offset((at.x - x) / (r * 0.8f), (at.y - y) / (r * 0.8f))
        val far = lean.getDistance()
        return if (far > 1f) lean / far else lean
    }
}

/** Where everything sits for one console and one screen. */
class TouchLayout(val keys: List<TouchKey>, val padX: Float, val padY: Float, val padR: Float, val stick: TouchStick? = null,
                  /** The second stick, under the right thumb. */ val second: TouchStick? = null,
                  /** How far past its edge the d-pad still feels a finger, in its radius. */ val padReach: Float = 1.6f) {
    /** Every button under one finger: between two, it presses both. */
    fun at(point: Offset): Int {
        var held = 0
        for (key in keys) if (key.holds(point)) held = held or key.button
        val dx = point.x - padX
        val dy = point.y - padY
        val far = hypot(dx, dy)
        if (far > padR * 0.2f && far < padR * padReach) {
            // Eight even directions.
            if (dx < -far * 0.38f) held = held or Pad.LEFT
            if (dx > far * 0.38f) held = held or Pad.RIGHT
            if (dy < -far * 0.38f) held = held or Pad.UP
            if (dy > far * 0.38f) held = held or Pad.DOWN
        }
        return held
    }
}

/** A console's buttons as they are shown: libretro's button, and the name printed on the real thing. */
internal class Faces(
    /** Under the right thumb. Two, three and six sit on a slant; four in a diamond (lower, right, left, upper) or a row. */
    val main: List<Pair<Int, String>>,
    val select: String? = "SELECT",
    val start: String? = "START",
    val left: Pair<Int, String>? = null,
    val right: Pair<Int, String>? = null,
    /** Small keys above the main ones: keypads and switches, four to a row. */
    val extra: List<Pair<Int, String>> = emptyList(),
    val row: Boolean = false,
    /** With a stick as well as a d-pad: which of the two is where the thumb rests. */
    val stick: Stick = Stick.None,
    /** Second shoulders, inside the first. */
    val left2: Pair<Int, String>? = null,
    val right2: Pair<Int, String>? = null,
    /** A second stick, beside the main buttons. */
    val second: Boolean = false,
)
internal enum class Stick { None, First, Second }

private val twoKeys = listOf(Pad.B to "B", Pad.A to "A")
/** The whole keypad, in its own order (1 2 3 / 4 5 6 / 7 8 9 / * 0 #), as the cores' keypad patch reads it. */
private fun keypad(star: String, hash: String) = (0 until 12).map { Pad.key(it) to listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", star, "0", hash)[it] }
private val diamond = listOf(Pad.B to "B", Pad.A to "A", Pad.Y to "Y", Pad.X to "X")
private val shoulderL = Pad.L to "L"
private val arcadeButtons = listOf(Pad.B to "1", Pad.A to "2", Pad.Y to "3", Pad.X to "4", Pad.L to "5", Pad.R to "6")
private val shoulderR = Pad.R to "R"

/**
 * PokeDaisy's companion core (PokeDaisy.kt): its quick menu and companion keys as second shoulders, beside L and R on the
 * GBA. Each housing places them in its own spot (skinLayout).
 */
private fun companionFaces(system: GameSystem) = if (system == GameSystem.GameBoyAdvance)
    Faces(twoKeys, left = shoulderL, right = shoulderR, left2 = com.samgoldsteinm.kestrellab.emulation.PokeDaisy.menuKey, right2 = com.samgoldsteinm.kestrellab.emulation.PokeDaisy.companionKey)
    else Faces(twoKeys, left = com.samgoldsteinm.kestrellab.emulation.PokeDaisy.menuKey, right = com.samgoldsteinm.kestrellab.emulation.PokeDaisy.companionKey)

/** Each from its emulator's own input code, the same as the iPhone and Windows apps name them. */
internal fun faces(system: GameSystem, wii: WiiController? = null): Faces =
    if (system in com.samgoldsteinm.kestrellab.emulation.PokeDaisy.systems && com.samgoldsteinm.kestrellab.emulation.PokeDaisy.keysShown()) companionFaces(system) else when (system) {
    GameSystem.N3ds -> Faces(diamond, left = shoulderL, right = shoulderR, stick = Stick.First)
    GameSystem.GameCube -> Faces(diamond, select = null, left = Pad.L2 to "L", right = Pad.R2 to "R", right2 = Pad.R to "Z", stick = Stick.First, second = true)
    GameSystem.Wii -> when (wii) {
        // The stick tilts the Remote; the d-pad stays where the thumb rests.
        WiiController.Sideways -> Faces(listOf(Pad.B to "1", Pad.A to "2"), select = "−", start = "+", left = Pad.Y to "B", right = Pad.X to "A", right2 = Pad.R2 to "SHAKE",
            stick = Stick.Second)
        WiiController.Classic -> Faces(diamond, select = "−", start = "+", left = Pad.L2 to "L", right = Pad.R2 to "R", left2 = Pad.L to "ZL", right2 = Pad.R to "ZR",
            stick = Stick.First, second = true)
        else -> Faces(listOf(Pad.B to "B", Pad.A to "A", Pad.Y to "Z", Pad.X to "C"), select = "2", start = "1", left = Pad.L to "−", right = Pad.R to "+",
            left2 = Pad.L2 to "SWING", right2 = Pad.R2 to "SHAKE", stick = Stick.First, second = true)
    }
    GameSystem.Snes, GameSystem.Uzebox, GameSystem.Ds -> Faces(diamond, left = shoulderL, right = shoulderR)
    GameSystem.Ps1 -> Faces(listOf(Pad.B to "✕", Pad.A to "○", Pad.Y to "□", Pad.X to "△"), left = Pad.L to "L1", right = Pad.R to "R1",
        left2 = Pad.L2 to "L2", right2 = Pad.R2 to "R2", stick = Stick.Second)
    GameSystem.Ps2 -> Faces(listOf(Pad.B to "✕", Pad.A to "○", Pad.Y to "□", Pad.X to "△"), left = Pad.L to "L1", right = Pad.R to "R1",
        left2 = Pad.L2 to "L2", right2 = Pad.R2 to "R2", stick = Stick.Second, second = true)
    GameSystem.WiiU, GameSystem.Switch, GameSystem.Switch2 -> Faces(diamond, select = "−", start = "+", left = shoulderL, right = shoulderR, left2 = Pad.L2 to "ZL", right2 = Pad.R2 to "ZR",
        stick = Stick.Second, second = true)
    // White and Black on the shoulders, as the core has them.
    GameSystem.Xbox -> Faces(listOf(Pad.B to "A", Pad.A to "B", Pad.Y to "X", Pad.X to "Y"), select = "BACK", left = Pad.L to "White", right = Pad.R to "Black",
        left2 = Pad.L2 to "LT", right2 = Pad.R2 to "RT", stick = Stick.Second, second = true)
    GameSystem.Vita -> Faces(listOf(Pad.B to "✕", Pad.A to "○", Pad.Y to "□", Pad.X to "△"), left = shoulderL, right = shoulderR,
        stick = Stick.Second, second = true)
    GameSystem.Psp -> Faces(listOf(Pad.B to "✕", Pad.A to "○", Pad.Y to "□", Pad.X to "△"), left = shoulderL, right = shoulderR, stick = Stick.Second)
    GameSystem.Saturn -> Faces(listOf(Pad.B to "A", Pad.A to "B", Pad.R to "C", Pad.Y to "X", Pad.X to "Y", Pad.L to "Z"), select = null,
        left = Pad.L2 to "L", right = Pad.R2 to "R")
    GameSystem.N64 -> Faces(listOf(Pad.B to "A", Pad.Y to "B"), select = null, left = Pad.SELECT to "L", right = Pad.R2 to "R", left2 = Pad.L2 to "Z",
        extra = listOf(Pad.L to "◀", Pad.X to "▲", Pad.A to "▼", Pad.R to "▶"), stick = Stick.First)
    GameSystem.Dreamcast -> Faces(diamond, select = null, left = Pad.L2 to "L", right = Pad.R2 to "R", stick = Stick.First)
    GameSystem.GameBoyAdvance -> Faces(twoKeys, left = shoulderL, right = shoulderR)
    GameSystem.Genesis, GameSystem.SegaCd -> Faces(listOf(Pad.Y to "A", Pad.B to "B", Pad.A to "C", Pad.L to "X", Pad.X to "Y", Pad.R to "Z"), select = "MODE")
    // blueMSX: the joystick's two triggers are A and B. Select would open its own keyboard; the app draws its own.
    GameSystem.Msx -> Faces(listOf(Pad.B to "2", Pad.A to "1"), select = null, start = null)
    // Its pad's six buttons, III II I below and IV V VI above, as Beetle PC-FX reads them.
    GameSystem.PcFx -> Faces(listOf(Pad.X to "III", Pad.B to "II", Pad.A to "I", Pad.Y to "IV", Pad.L to "V", Pad.R to "VI"), start = "RUN")
    // The home computers' joysticks: one fire button; Select and Start are keys the games ask for (VICE's F1 and Return,
    // PUAE's Esc and Return). The keyboard button opens the rest.
    GameSystem.C64 -> Faces(listOf(Pad.B to "FIRE"), select = "F1", start = "RETURN")
    GameSystem.Amiga -> Faces(listOf(Pad.B to "FIRE", Pad.A to "2"), select = "ESC", start = "RETURN")
    GameSystem.Pet -> Faces(listOf(Pad.B to "FIRE"), select = "F1", start = "RETURN")
    // The Atari's own START and SELECT keys, which its games ask for.
    GameSystem.Atari8bit -> Faces(listOf(Pad.B to "FIRE"))
    GameSystem.Vic20 -> Faces(listOf(Pad.B to "FIRE"), select = "F1", start = "RETURN")
    GameSystem.Zx81 -> Faces(listOf(Pad.B to "FIRE"), select = null, start = null)
    GameSystem.ZxSpectrum -> Faces(listOf(Pad.B to "FIRE"), select = null, start = null)
    GameSystem.AmstradCpc -> Faces(listOf(Pad.B to "FIRE"), select = null, start = null)
    GameSystem.Plus4 -> Faces(listOf(Pad.B to "FIRE"), select = "F1", start = "RETURN")
    GameSystem.C128 -> Faces(listOf(Pad.B to "FIRE"), select = "F1", start = "RETURN")
    GameSystem.AtariSt -> Faces(listOf(Pad.B to "FIRE"), select = null, start = null)
    GameSystem.Sg1000 -> Faces(listOf(Pad.B to "1", Pad.A to "2"), select = null, start = "PAUSE")
    GameSystem.MasterSystem -> Faces(listOf(Pad.B to "1", Pad.A to "2"), select = "RESET", start = "PAUSE")
    GameSystem.GameGear -> Faces(listOf(Pad.B to "1", Pad.A to "2"), select = null)
    GameSystem.PcEngine, GameSystem.SuperGrafx -> Faces(listOf(Pad.B to "II", Pad.A to "I"), start = "RUN")
    GameSystem.Atari2600 -> Faces(listOf(Pad.B to "FIRE"), start = "RESET")
    GameSystem.Atari5200 -> Faces(listOf(Pad.B to "2", Pad.A to "1"), select = "PAUSE", extra = keypad("*", "#"))
    GameSystem.Atari7800 -> Faces(listOf(Pad.B to "1", Pad.A to "2"), start = "PAUSE", right = Pad.X to "RESET")
    GameSystem.Lynx -> Faces(twoKeys, select = null, start = "PAUSE", left = Pad.L to "OPT 1", right = Pad.R to "OPT 2")
    GameSystem.Jaguar -> Faces(listOf(Pad.Y to "C", Pad.B to "B", Pad.A to "A"), select = "PAUSE", start = "OPTION",
        extra = listOf(Pad.X to "0", Pad.L to "1", Pad.R to "2", Pad.L2 to "3", Pad.R2 to "4", Pad.L3 to "5", Pad.R3 to "6"))
    GameSystem.VirtualBoy -> Faces(twoKeys, left = shoulderL, right = shoulderR,
        extra = listOf(Pad.R2 to "◀", Pad.L2 to "▲", Pad.L3 to "▼", Pad.R3 to "▶"))
    GameSystem.NeoGeoPocket -> Faces(listOf(Pad.B to "A", Pad.A to "B"), select = null, start = "OPTION")
    GameSystem.WonderSwan -> Faces(twoKeys, select = "TURN", extra = listOf(Pad.R2 to "Y1", Pad.R to "Y2", Pad.L2 to "Y3", Pad.L to "Y4"))
    GameSystem.NeoGeo -> Faces(listOf(Pad.B to "A", Pad.A to "B", Pad.Y to "C", Pad.X to "D"), select = "COIN")
    // MAME's buttons 1 to 6 on B, A, Y, X, L, R (its libretro input), as many as the game being played has.
    GameSystem.Arcade -> Faces(arcadeButtons.take(ArcadeSets.playingButtons), select = "COIN")
    // Flycast's: 1 to 4 on B, A, Y, X, then 5 on R and 6 on L; the Atomiswave has five.
    GameSystem.Naomi -> Faces(listOf(Pad.B to "1", Pad.A to "2", Pad.Y to "3", Pad.X to "4", Pad.R to "5", Pad.L to "6"), select = "COIN")
    GameSystem.Atomiswave -> Faces(listOf(Pad.B to "1", Pad.A to "2", Pad.Y to "3", Pad.X to "4", Pad.R to "5"), select = "COIN")
    // The CD's own pad: A B C D in a row, with SELECT and START.
    GameSystem.NeoGeoCd -> Faces(listOf(Pad.B to "A", Pad.A to "B", Pad.Y to "C", Pad.X to "D"), row = true)
    GameSystem.ColecoVision -> Faces(listOf(Pad.B to "L", Pad.A to "R"), select = null, start = null, extra = keypad("*", "#"))
    GameSystem.Intellivision -> Faces(listOf(Pad.A to "L", Pad.Y to "TOP", Pad.B to "R"), select = "SWAP", start = "PAUSE", extra = keypad("CLR", "ENT"))
    GameSystem.PokemonMini -> Faces(twoKeys, select = "POWER", start = null, left = Pad.L to "SHAKE", right = Pad.R to "C")
    GameSystem.Vectrex -> Faces(listOf(Pad.A to "1", Pad.B to "2", Pad.X to "3", Pad.Y to "4"), select = null, start = null, row = true)
    GameSystem.GameAndWatch -> Faces(listOf(Pad.B to "2", Pad.A to "1", Pad.Y to "4", Pad.X to "3"), select = null, start = null,
        extra = listOf(Pad.L to "A", Pad.R to "B", Pad.L2 to "TIME"))
    GameSystem.Odyssey2 -> Faces(listOf(Pad.B to "FIRE"), select = "KEYS", start = null,
        extra = listOf(Pad.X to "0", Pad.L to "1", Pad.R to "2", Pad.L2 to "3", Pad.R2 to "4", Pad.L3 to "5", Pad.R3 to "6", Pad.Y to "▶"))
    GameSystem.ChannelF -> Faces(listOf(Pad.B to "PUSH", Pad.A to "↻", Pad.Y to "↺", Pad.X to "PULL"), select = "SWAP", start = "KEYS")
    GameSystem.SuperCassetteVision -> Faces(listOf(Pad.B to "2", Pad.A to "1"), select = "KEYS", start = "PAUSE")
    GameSystem.CreatiVision -> Faces(listOf(Pad.B to "L", Pad.A to "R"), select = "START 1", start = "START 2", right = Pad.L2 to "SHIFT")
    GameSystem.MyVision -> Faces(listOf(Pad.B to "1", Pad.A to "2", Pad.Y to "3", Pad.X to "4"), select = "E", start = "14", row = true,
        extra = listOf(Pad.L2 to "+4", Pad.R2 to "+8", Pad.R to "13"))
    GameSystem.Vmu, GameSystem.Arduboy -> Faces(twoKeys, select = null, start = null)
    GameSystem.Chip8 -> Faces(listOf(Pad.B to "0", Pad.A to "6", Pad.Y to "2", Pad.X to "C"), select = "3", start = "1",
        extra = listOf(Pad.L to "4", Pad.R to "A", Pad.L2 to "B", Pad.R2 to "D", Pad.L3 to "E", Pad.R3 to "F"))
    GameSystem.Pico8 -> Faces(listOf(Pad.B to "O", Pad.A to "X"), select = null, start = "PAUSE")
    GameSystem.Tic80, GameSystem.MicroW8 -> Faces(listOf(Pad.B to "A", Pad.A to "B", Pad.Y to "X", Pad.X to "Y"), select = null, start = null)
    GameSystem.Wasm4 -> Faces(listOf(Pad.B to "Z", Pad.A to "X"), select = null, start = null)
    GameSystem.LowResNx -> Faces(twoKeys, select = null, start = "PAUSE")
    GameSystem.GameTank -> Faces(listOf(Pad.A to "A", Pad.B to "B", Pad.X to "C"), select = null)
    else -> Faces(twoKeys)
}

/** The console's own buttons, with the names printed on them: what a controller's buttons and held buttons can be. */
fun consoleButtons(system: GameSystem): List<Pair<Int, String>> {
    val faces = faces(system)
    val switches = if (system != GameSystem.Atari2600) emptyList() else listOf(Pad.L to "Left difficulty A", Pad.L2 to "Left difficulty B",
        Pad.R to "Right difficulty A", Pad.R2 to "Right difficulty B", Pad.L3 to "Colour", Pad.R3 to "Black and white")
    return (faces.main + listOfNotNull(faces.left, faces.right, faces.left2, faces.right2) + faces.extra + switches +
        listOfNotNull(faces.select?.let { Pad.SELECT to it }, faces.start?.let { Pad.START to it })).distinctBy { it.first }
}

/**
 * `top` is where the buttons' part of the screen begins: the whole height sideways, the part under the picture upright.
 * Sideways the buttons sit where thumbs rest, a little under the middle, at the same distance from the edges on a phone
 * and on a tablet.
 */
fun touchLayout(system: GameSystem, size: IntSize, left: Float, right: Float, top: Float, bottom: Float, density: Float, scale: Float, wii: WiiController? = null): TouchLayout {
    val dp = density * scale
    val sideways = size.width > size.height
    val room = bottom - top
    val padX = left + 98 * dp
    val keysX = size.width - right - 98 * dp
    val middle = if (sideways) top + room * 0.6f else top + room * 0.47f
    val keys = mutableListOf<TouchKey>()
    val faces = faces(system, wii)
    fun place(index: Int, dx: Float, dy: Float, r: Float) {
        val (button, label) = faces.main[index]
        keys += TouchKey(button, label, keysX + dx * dp, middle + dy * dp, r * dp)
    }
    when {
        faces.main.size == 1 -> place(0, 8f, 0f, 42f)
        faces.main.size == 2 -> { place(0, -36f, 20f, 34f); place(1, 40f, -14f, 34f) }
        faces.main.size == 3 -> { place(0, -58f, 24f, 28f); place(1, 0f, 4f, 28f); place(2, 58f, -16f, 28f) }
        faces.row -> for (i in 0..3) place(i, -69f + 46f * i, 0f, 22f)
        faces.main.size == 4 -> { place(0, 0f, 48f, 31f); place(1, 48f, 0f, 31f); place(2, -48f, 0f, 31f); place(3, 0f, -48f, 31f) }
        else -> {
            place(0, -58f, 42f, 28f); place(1, 0f, 22f, 28f); place(2, 58f, 2f, 28f)
            place(3, -64f, -18f, 20f); place(4, -8f, -38f, 20f); place(5, 48f, -58f, 20f)
        }
    }
    // The small keys clear the main ones, and the right shoulder clears them.
    var over = keys.minOf { it.y - it.r }
    // A whole keypad (twelve keys) is three to a row like the real one, and smaller, so its four rows still fit sideways.
    val pad = faces.extra.size == 12
    val (columns, step, radius) = if (pad) Triple(3, 36f, 15f) else Triple(4, 42f, 18f)
    faces.extra.chunked(columns).asReversed().forEach { row ->
        val y = over - (radius + 9) * dp
        row.forEachIndexed { i, (button, label) -> keys += TouchKey(button, label, keysX + (i - (row.size - 1) / 2f) * step * dp, y, radius * dp) }
        over = y - radius * dp
    }
    val shoulder = middle - 128 * dp
    val least = top + 22 * dp
    faces.left?.let { (button, label) -> keys += TouchKey(button, label, left + 62 * dp, shoulder.coerceAtLeast(least), 19 * dp, true) }
    faces.right?.let { (button, label) ->
        val y = if (faces.extra.isEmpty()) shoulder else minOf(shoulder, over - 27 * dp)
        keys += TouchKey(button, label, size.width - right - 62 * dp, y.coerceAtLeast(least), 19 * dp, true)
    }
    faces.left2?.let { (button, label) -> keys += TouchKey(button, label, left + 150 * dp, shoulder.coerceAtLeast(least), 19 * dp, true) }
    faces.right2?.let { (button, label) -> keys += TouchKey(button, label, size.width - right - 150 * dp, shoulder.coerceAtLeast(least), 19 * dp, true) }
    val low = if (sideways) (middle + 122 * dp).coerceAtMost(bottom - 20 * dp) else bottom - 34 * dp
    val both = faces.select != null && faces.start != null
    val selectX = if (sideways) padX else size.width / 2f - (if (both) 50 * dp else 0f)
    val startX = if (sideways) keysX else size.width / 2f + (if (both) 50 * dp else 0f)
    faces.select?.let { keys += TouchKey(Pad.SELECT, it, selectX, low, 13 * dp, true) }
    faces.start?.let { keys += TouchKey(Pad.START, it, startX, low, 13 * dp, true) }
    if (faces.stick == Stick.None) return TouchLayout(keys, padX, middle, 74 * dp)
    // The one used less sits beside the other, lower and nearer the middle, where the thumb can still reach it.
    val beside = if (sideways) padX + 132 * dp else (padX + 122 * dp).coerceAtMost(size.width / 2f - 8 * dp)
    val lower = (middle + 70 * dp).coerceAtMost(bottom - 52 * dp)
    if (faces.second) {
        // Two small ones. Sideways they face each other across the middle; upright there is only room under the big ones.
        val (pad, aim) = if (sideways) Offset(beside, lower) to Offset(keysX - 132 * dp, lower)
            else (middle + 118 * dp).coerceAtMost(bottom - 44 * dp).let { Offset(padX, it) to Offset(keysX, it) }
        val small = (if (sideways) 46 else 38) * dp
        return TouchLayout(keys, pad.x, pad.y, small, TouchStick(padX, middle, 66 * dp), TouchStick(aim.x, aim.y, small))
    }
    return if (faces.stick == Stick.First) TouchLayout(keys, beside, lower, 46 * dp, TouchStick(padX, middle, 66 * dp))
    else TouchLayout(keys, padX, middle, 74 * dp, TouchStick(beside, lower, 46 * dp))
}

/**
 * The touch buttons, in the app's own glass. Fingers can slide from one to the next, and any number can be down. A
 * finger that lands on no button touches the picture instead, which the DS's lower screen feels. With no layout (a
 * controller is doing the buttons) only the picture is there to touch.
 */
@Composable
fun TouchPad(layout: TouchLayout?, skin: SkinArt? = null, overlay: FullViewPlan? = null, overlayArt: OverlayArt? = null, opacity: Float = Prefs.padOpacity) {
    var held by remember { mutableIntStateOf(0) }
    var lean by remember { mutableStateOf(Offset.Zero) }
    var lean2 by remember { mutableStateOf(Offset.Zero) }
    val view = LocalView.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val p = colours
    DisposableEffect(Unit) { onDispose { Pads.touch(0); Pads.point(null) } }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = if (skin != null || overlay != null) 1f else opacity }.pointerInput(layout) {
        // The finger on the picture, if any: it keeps touching it wherever it slides.
        var pen: PointerId? = null
        var thumb: PointerId? = null
        var thumb2: PointerId? = null
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    var now = 0
                    for (change in event.changes) {
                        val stick = layout?.stick
                        if (stick != null && thumb == null && change.pressed && !change.previousPressed && stick.holds(change.position)) thumb = change.id
                        if (stick != null && change.id == thumb) {
                            lean = if (change.pressed) stick.lean(change.position) else Offset.Zero
                            if (!change.pressed) thumb = null
                            Pads.touch(held, lean.x, lean.y, lean2.x, lean2.y)
                            change.consume()
                            continue
                        }
                        val second = layout?.second
                        if (second != null && thumb2 == null && change.pressed && !change.previousPressed && second.holds(change.position)) thumb2 = change.id
                        if (second != null && change.id == thumb2) {
                            lean2 = if (change.pressed) second.lean(change.position) else Offset.Zero
                            if (!change.pressed) thumb2 = null
                            Pads.touch(held, lean.x, lean.y, lean2.x, lean2.y)
                            change.consume()
                            continue
                        }
                        val buttons = if (change.pressed && change.id != pen) layout?.at(change.position) ?: 0 else 0
                        now = now or buttons
                        if (change.pressed && !change.previousPressed && buttons == 0 && pen == null) pen = change.id
                        if (change.id == pen) {
                            Pads.point(if (change.pressed) change.position else null)
                            if (!change.pressed) pen = null
                        }
                        change.consume()
                    }
                    if (now != held) {
                        // A touch for each new press, none for letting go.
                        if (Prefs.vibration && now and held.inv() != 0) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        held = now
                        Pads.touch(now, lean.x, lean.y, lean2.x, lean2.y)
                    }
                }
            }
        } finally {
            held = 0
            lean = Offset.Zero
            lean2 = Offset.Zero
            Pads.touch(0)
            Pads.point(null)
        }
    }) {
        if (layout == null) return@Canvas
        if (skin != null) {
            drawSkin(skin, held or Pads.latched, lean, lean2)
            return@Canvas
        }
        if (overlay != null) {
            // Full view: nothing shows until its pictures are drawn, a moment after the game starts; the buttons work meanwhile.
            overlayArt?.let { drawOverlay(overlay.pieces, it, held or Pads.latched, lean, lean2, opacity) }
            return@Canvas
        }
        drawGlassPad(layout, held, Pads.latched, lean, lean2, measurer, density.density, density.fontScale, p.brand, Prefs.padTint.colour)
    }
}

/**
 * The glass buttons of `layout`, as the touch layer draws them while playing and the list of looks shows them: `held`
 * buttons lit, sticks leaning by `lean` and `lean2`. `px` is the screen's density.
 */
fun DrawScope.drawGlassPad(layout: TouchLayout, held: Int, latched: Int, lean: Offset, lean2: Offset, measurer: TextMeasurer, px: Float, fontScale: Float,
                           brand: Brush, tint: Color?) {
    val under = android.graphics.Paint().apply {
        isAntiAlias = true
        color = android.graphics.Color.argb(120, 0, 0, 0)
        maskFilter = android.graphics.BlurMaskFilter(3.5f * px, android.graphics.BlurMaskFilter.Blur.NORMAL)
    }

    /** A cap of glass, clear or tinted: its shadow on the picture, its body, the light on its upper half, and a bright edge. */
    fun cap(shape: Path, on: Boolean) {
        val box = shape.getBounds()
        val down = (if (on) 1f else 3f) * px
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val saved = canvas.save()
            canvas.clipOutPath(shape.asAndroidPath())
            canvas.translate(0f, down)
            canvas.drawPath(shape.asAndroidPath(), under)
            canvas.restoreToCount(saved)
        }
        drawPath(shape, Color.Black.copy(alpha = if (on) 0.12f else 0.30f))
        tint?.let { drawPath(shape, it, alpha = if (on) 0.3f else 0.62f) }
        if (on) drawPath(shape, brand, alpha = 0.55f)
        drawPath(shape, Color.White.copy(alpha = if (on) 0.22f else 0.08f))
        drawPath(shape, Brush.verticalGradient(0f to Color.White.copy(alpha = if (on) 0.14f else 0.26f), 0.55f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.16f), startY = box.top, endY = box.bottom))
        drawPath(shape, Brush.linearGradient(0f to Color.White.copy(alpha = 0.85f), 0.4f to Color.White.copy(alpha = 0.32f),
            0.7f to Color.White.copy(alpha = 0.20f), 1f to Color.White.copy(alpha = 0.50f), start = box.topLeft, end = box.bottomRight), style = Stroke(1.3f * px))
    }
    val lettering = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 0.5f * px), 2f * px)
    for (key in layout.keys) {
        val on = (held or latched) and key.button != 0
        val half = if (key.pill) key.r * 1.9f else key.r
        val corner = Offset(key.x - half, key.y - key.r)
        val size = Size(half * 2, key.r * 2)
        val round = CornerRadius(key.r)
        cap(Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(corner.x, corner.y, corner.x + size.width, corner.y + size.height, round)) }, on)
        val points = key.r * (if (key.pill) (if (key.label.length > 6) 0.72f else if (key.label.length > 1) 0.85f else 1f) else (1.5f / key.label.length).coerceIn(0.42f, 0.75f)) / px / fontScale
        val text = measurer.measure(key.label, TextStyle(Color.White, points.sp, FontWeight(800), fontFamily = Rounded, shadow = lettering))
        drawText(text, topLeft = Offset(key.x - text.size.width / 2f, key.y - text.size.height / 2f))
    }
    for ((stick, lean) in listOf(layout.stick to lean, layout.second to lean2)) if (stick != null) {
        fun round(at: Offset, r: Float) = Path().apply { addOval(androidx.compose.ui.geometry.Rect(at, r)) }
        val middle = Offset(stick.x, stick.y)
        cap(round(middle, stick.r), false)
        cap(round(middle + lean * (stick.r * 0.5f), stick.r * 0.56f), lean != Offset.Zero)
    }
    // The d-pad: one rounded cross, each arm lighting on its own.
    val r = layout.padR
    val arm = r * 0.36f
    val cross = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(layout.padX - arm, layout.padY - r, layout.padX + arm, layout.padY + r, CornerRadius(arm * 0.5f)))
        op(this, Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(layout.padX - r, layout.padY - arm, layout.padX + r, layout.padY + arm, CornerRadius(arm * 0.5f)))
        }, androidx.compose.ui.graphics.PathOperation.Union)
    }
    cap(cross, false)
    fun arm(button: Int, x: Float, y: Float) {
        if (held and button == 0) return
        val middle = Offset(layout.padX + x * (r + arm) / 2, layout.padY + y * (r + arm) / 2)
        val half = if (x != 0f) Size((r - arm) / 2, arm) else Size(arm, (r - arm) / 2)
        drawRoundRect(brand, Offset(middle.x - half.width, middle.y - half.height), Size(half.width * 2, half.height * 2), CornerRadius(arm * 0.5f), alpha = 0.6f)
    }
    arm(Pad.LEFT, -1f, 0f); arm(Pad.RIGHT, 1f, 0f); arm(Pad.UP, 0f, -1f); arm(Pad.DOWN, 0f, 1f)
    // An arrow on each arm.
    for ((x, y) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
        val tip = Offset(layout.padX + x * r * 0.80f, layout.padY + y * r * 0.80f)
        val back = Offset(layout.padX + x * r * 0.64f, layout.padY + y * r * 0.64f)
        val half = r * 0.10f
        drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(back.x + y * half, back.y + x * half); lineTo(back.x - y * half, back.y - x * half); close() },
            Color.White.copy(alpha = 0.7f))
    }
}

/** The colour of the touch buttons' glass: Kestrel's own set. */
enum class PadTint(val label: String, val colour: Color?) {
    Clear("Clear", null),
    Smoke("Smoke", Color(0xFF15171C)),
    Lagoon("Lagoon", Color(0xFF138A8A)),
    Ember("Ember", Color(0xFFD9542B)),
    Moss("Moss", Color(0xFF4F7A2A)),
    Plum("Plum", Color(0xFF6B3A8C)),
    Rose("Rose", Color(0xFFD45A86)),
    Sky("Sky", Color(0xFF2F78D0)),
}
