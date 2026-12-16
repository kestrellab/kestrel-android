package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.Shortcut
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/*
 * Full view, as on the iPhone: the game's picture as large as it fits, and the touch controls over it, each console's own
 * buttons where its controller has them. Per console: Console skin or the full-screen overlay; the overlay's look
 * (Console, White, Clear or Tinted), its opacity, and where Move overlay buttons put and sized each part, upright and
 * sideways apart. The buttons are drawn by the same code as the console skins (SkinArt.kt), and feel touches in the very
 * shapes drawn.
 */

/** How the full-screen overlay's buttons look, with the iPhone's names. */
enum class OverlayLook(val label: String) {
    /** The console's own buttons, in its colours. */
    Console("Console"),
    /** The console's own buttons, in white plastic with grey letters. */
    White("White"),
    Clear("Clear"),
    /** Glass in a colour of the player's. */
    Tinted("Tinted");

    val consoleButtons get() = this == Console || this == White
}

/** Where Move overlay buttons put one part: moved by dx and dy (dp) from its own place, and sized by `scale`. */
data class OverlaySpot(val dx: Float = 0f, val dy: Float = 0f, val scale: Float = 1f)

/** Each console's touch-control choices, kept in Prefs. */
object TouchControls {
    /** The full-screen overlay (Full view) rather than the console skin. Glass buttons chosen in an older build count as it. */
    fun fullView(system: GameSystem): Boolean = Prefs.consoleChoice("display", system)?.let { it == "full" }
        ?: (Prefs.consoleLook(system) ?: Prefs.padLook).equals(LOOK_GLASS, ignoreCase = true)

    fun setFullView(system: GameSystem, full: Boolean) = Prefs.setConsoleChoice("display", system, if (full) "full" else "skin")

    fun look(system: GameSystem) = OverlayLook.entries.firstOrNull { it.name == Prefs.consoleChoice("overlayLook", system) } ?: OverlayLook.Console
    fun setLook(system: GameSystem, look: OverlayLook) = Prefs.setConsoleChoice("overlayLook", system, look.name)

    fun tint(system: GameSystem): Int = Prefs.consoleChoice("tint", system)?.toLongOrNull(16)?.let { (it or 0xFF000000L).toInt() } ?: defaultTint(system)
    fun setTint(system: GameSystem, colour: Int) = Prefs.setConsoleChoice("tint", system, "%06X".format(colour and 0xFFFFFF))

    /** The overlay's opacity, 60% until the player changes it, as on the iPhone. */
    fun opacity(system: GameSystem): Float = Prefs.consoleChoice("opacity", system)?.toFloatOrNull()?.coerceIn(0.1f, 1f) ?: 0.6f
    fun setOpacity(system: GameSystem, value: Float) = Prefs.setConsoleChoice("opacity", system, value.coerceIn(0.1f, 1f).toString())

    /** Where Move overlay buttons put each part, sideways (`wide`) or upright. */
    fun spots(system: GameSystem, wide: Boolean): Map<String, OverlaySpot> {
        val saved = Prefs.consoleChoice("overlay", system) ?: return emptyMap()
        return runCatching {
            val side = JSONObject(saved).optJSONObject(if (wide) "wide" else "tall") ?: return emptyMap()
            side.keys().asSequence().associateWith { id ->
                val v = side.getJSONArray(id)
                OverlaySpot(v.getDouble(0).toFloat(), v.getDouble(1).toFloat(), v.getDouble(2).toFloat())
            }
        }.getOrDefault(emptyMap())
    }

    fun saveSpots(system: GameSystem, wide: Boolean, spots: Map<String, OverlaySpot>) {
        val all = runCatching { JSONObject(Prefs.consoleChoice("overlay", system) ?: "{}") }.getOrDefault(JSONObject())
        val side = JSONObject()
        for ((id, spot) in spots) if (spot != OverlaySpot()) side.put(id, JSONArray(listOf(spot.dx.toDouble(), spot.dy.toDouble(), spot.scale.toDouble())))
        all.put(if (wide) "wide" else "tall", side)
        Prefs.setConsoleChoice("overlay", system, all.toString())
    }

    /** Each console's tint until the player picks one, as on the iPhone. */
    fun defaultTint(system: GameSystem): Int = (0xFF000000 or when (system) {
        GameSystem.GameBoyAdvance -> 0x8A5CF6L
        GameSystem.Nes -> 0xC8302AL
        GameSystem.Snes -> 0x7D6FD8L
        GameSystem.N64 -> 0x2F64D6L
        GameSystem.Genesis -> 0x3A3A42L
        GameSystem.GameBoy -> 0x6E8F2EL
        GameSystem.GameBoyColor -> 0x6A3FD0L
        GameSystem.Ds -> 0x5F7FA8L
        else -> 0x6E5CF0L
    }).toInt()

    /** The tints offered for Tinted: the console's own, then Kestrel's glass colours. */
    fun tints(system: GameSystem): List<Int> =
        (listOf(defaultTint(system)) + PadTint.entries.mapNotNull { tint -> tint.colour?.toArgb() }).distinct()

    /** Move overlay buttons, open over the paused game. */
    var editing by mutableStateOf(false)

    /** The pause menu opens at the Touch controls sheet. */
    var sheet by mutableStateOf(false)

    /** Whether a console has the overlay at all (iPhone OS games play in touchHLE's own window). */
    fun offered(system: GameSystem) = skinSpec(system) != null
}

/** The colours of the overlay's console look: the console's own, letters on the caps and printed names light over the picture. */
fun overlayStyle(system: GameSystem, look: OverlayLook, wii: WiiController?): SkinStyle {
    val own = originalStyle(system).copy(outside = false, label = c(0xE6E6EC))
    if (look != OverlayLook.White) return own
    val white = c(0xF3F4F6)
    val ink = c(0x7E838D)
    val faces = skinSpec(system, wii)?.faces.orEmpty()
    return own.copy(dpad = c(0xEEEFF2), face = white, faceText = ink, key = white, keyText = ink, stick = c(0xF4F5F7), translucent = false,
        metallic = false, rgbLights = false, faceFill = faces.associate { it.label to white }, faceInk = faces.associate { it.label to ink })
}

/** One part of the overlay that moves and sizes on its own: its controls, their box in layout units, and its centre on screen. */
class OverlayPiece(val id: String, val title: String, val controls: List<SkinControl>, val bounds: Rect, val cx: Float, val cy: Float,
                   override val scale: Float) : SkinMap {
    override fun x(u: Float) = cx + (u - bounds.center.x) * scale
    override fun y(u: Float) = cy + (u - bounds.center.y) * scale
    /** Where it is on the screen, in pixels. */
    val area get() = px(bounds)
}

/** A shortcut floating over the picture: its place (0 to 3), its id in Move overlay buttons, its centre and size in pixels. */
class OverlayQuick(val slot: Int, val cx: Float, val cy: Float, val size: Float) {
    val id get() = "quick.$slot"
    val area get() = Rect(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
}

/** Everything Full view puts on one screen: the pieces, the shortcuts, the picture's room and the touch areas. */
class FullViewPlan(val layout: SkinLayout, val wide: Boolean, val pieces: List<OverlayPiece>, val quick: List<OverlayQuick>,
                   val picture: android.graphics.Rect) {
    private val pieceOf = java.util.IdentityHashMap<SkinControl, OverlayPiece>().apply { for (p in pieces) for (c in p.controls) put(c, p) }
    val touch: TouchLayout = skinTouch(layout) { pieceOf.getValue(it) }
    /** MENU, in pixels: tapping it pauses the game. */
    val menu: Rect? = pieces.firstNotNullOfOrNull { p -> p.controls.firstOrNull { it.part == SkinPart.Menu }?.let { p.px(it.frame) } }
    /** The Wii U's swap key, in pixels. */
    val swap: Rect? = pieces.firstNotNullOfOrNull { p -> p.controls.firstOrNull { it.part == SkinPart.Swap }?.let { p.px(it.frame) } }
    /** What the drawing depends on besides positions: redrawn only when one of these changes. */
    val drawingKey: List<Any> get() = listOf(layout.system, wide) + pieces.map { it.id to it.scale }
}

/** What a Full view plan is made from, so Move overlay buttons can make it again with other spots. */
data class FullViewRoom(val system: GameSystem, val wii: WiiController?, val width: Float, val height: Float, val left: Float, val top: Float,
                        val right: Float, val bottom: Float, val density: Float, val size: Float,
                        /** The shortcuts this game can use, by their place (0 to 3); empty with the shortcuts off. */
                        val shortcuts: List<Int>) {
    val wide get() = width > height
    fun plan(spots: Map<String, OverlaySpot>) = fullViewPlan(this, spots)
}

/**
 * Where everything goes in Full view, after the iPhone's overlay: the console skin's own controls, sideways from its wide
 * layout and upright from its controls alone. Parts on the left keep to the left edge and parts on the right to the right
 * edge; sideways the shoulder buttons stay at the top and the rest go to the bottom, upright everything sits at the
 * bottom. The shortcuts float beside L and R sideways (the d-pad and buttons move down to make room), and in a row above
 * the controls upright. MENU is at the top in the middle upright. Null for a console with no skin.
 */
fun fullViewPlan(room: FullViewRoom, spots: Map<String, OverlaySpot>): FullViewPlan? {
    val width = room.width
    val height = room.height
    if (width <= 0 || height <= 0) return null
    val wide = room.wide
    val system = room.system
    val layout = skinLayout(system, wide, Size.Zero, null, room.wii) ?: return null
    val dp = room.density
    val deckTop = if (wide) 0f else layout.deck.top
    val lw = layout.size.width
    val lh = if (wide) layout.size.height else layout.deck.height
    val aw = width - room.left - room.right
    val ah = height - room.top - room.bottom
    val s = minOf(aw / lw, ah / lh, 1.12f * dp * room.size)
    val extra = aw - lw * s
    // Upright, the lowest control sits just above the bottom edge, as on the iPhone, however low its deck has room for it.
    val lowest = layout.controls.filter { it.group != null }.maxOfOrNull { it.frame.bottom }?.minus(deckTop) ?: lh
    val lift = ah - lh * s + if (wide) 0f else max(0f, (lh - lowest) * s - 28 * room.density)
    val shift = lift / s
    val controls = layout.controls
    fun leftSide(r: Rect) = r.center.x < lw / 2
    fun shoulder(c: SkinControl) = c.group == SkinGroup.LeftShoulders || c.group == SkinGroup.RightShoulders
    fun lowers(g: SkinGroup?) = g == SkinGroup.Dpad || g == SkinGroup.Faces || g == SkinGroup.LeftStick || g == SkinGroup.RightStick
    fun lowered(c: SkinControl): Boolean {
        if (lowers(c.group)) return true
        if (c.group != SkinGroup.Keys || !wide) return false
        val left = leftSide(c.frame)
        val main = controls.filter { lowers(it.group) && leftSide(it.frame) == left }
        val top = main.minOfOrNull { it.frame.top } ?: return false
        val bottom = main.maxOf { it.frame.bottom }
        return c.frame.center.y > top && c.frame.center.y < bottom
    }
    val menuAtTop = !wide || system == GameSystem.N64
    // Only the shortcuts this game can use, closed up: rewind and save stay on the left, fast forward and load on the right.
    val quickSlots = room.shortcuts
    val quickCount = quickSlots.size
    val leftCount = quickSlots.count { it < 2 }

    // How far the d-pad, sticks and buttons on one side move down sideways so the shortcuts fit under the shoulder button.
    fun push(left: Boolean): Float {
        if (!wide || quickCount == 0) return 0f
        if (system == GameSystem.N64) return if (left) 0f else -24f
        val mine = controls.filter { it.group != null && leftSide(it.frame) == left }
        val low = mine.filter(::lowered)
        val shoulderBottom = mine.filter(::shoulder).maxOfOrNull { it.frame.bottom } ?: return 0f
        val top = low.minOfOrNull { it.frame.top } ?: return 0f
        val bottom = low.maxOf { it.frame.bottom }
        val spanLeft = low.minOf { it.frame.left }
        val spanRight = low.maxOf { it.frame.right }
        val below = controls.filter { leftSide(it.frame) == left && (it.group != null || !menuAtTop) && !lowered(it) && !shoulder(it) &&
            it.frame.top > bottom && it.frame.right > spanLeft && it.frame.left < spanRight }
        val roomBelow = (below.minOfOrNull { it.frame.top } ?: lh) - bottom - 8
        return max(0f, minOf(60f, roomBelow, max(24f, shoulderBottom + 94 - (top + shift))))
    }
    val pushLeft = push(true)
    val pushRight = push(false)

    // The pieces: the face buttons together, a keypad together, everything else on its own.
    val groups = mutableListOf<Triple<String, String, List<SkinControl>>>()
    val faces = controls.filter { it.part == SkinPart.Face }
    if (faces.isNotEmpty()) groups += Triple("Face buttons", "Buttons", faces)
    val keypad = controls.filter { it.group == SkinGroup.Keypad }
    if (keypad.isNotEmpty()) groups += Triple("Keypad", "Keypad", keypad)
    val taken = mutableSetOf<String>()
    for (control in controls) {
        if (control.part == SkinPart.Face || control.group == SkinGroup.Keypad) continue
        val title = when (control.part) {
            SkinPart.Dpad -> "D-pad"
            SkinPart.Stick -> if (control.stick == 0) "Left stick" else "Right stick"
            SkinPart.Menu -> "MENU"
            else -> control.label.ifEmpty { "Button" }
        }
        var id = title
        var n = 2
        while (!taken.add(id)) id = "$title ${n++}"
        groups += Triple(id, title, listOf(control))
    }
    val pieces = groups.map { (id, title, members) ->
        val box = members.map { it.frame }.reduce { a, b -> Rect(min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom)) }
        val margin = if (members.first().part == SkinPart.Face) when (layout.kind) { SkinKind.Snes -> 22f; SkinKind.SixButton -> 16f; SkinKind.Nes -> 10f; else -> 5f } else 5f
        val bounds = box.inflate(margin)
        val relY = bounds.center.y - deckTop
        val first = members.first()
        var x: Float
        var y: Float
        if (first.part == SkinPart.Menu && menuAtTop) {
            x = room.left + aw / 2
            y = room.top + 25 * dp
        } else {
            val isLeft = bounds.center.x < lw * 0.42f
            val isRight = bounds.center.x > lw * 0.58f
            x = room.left + bounds.center.x * s + if (isLeft) 0f else if (isRight) extra else extra / 2
            y = room.top + relY * s
            if (!wide || (members.none(::shoulder) && relY > 40)) y += lift
            if (wide && lowered(first)) y += (if (leftSide(first.frame)) pushLeft else pushRight) * s
        }
        val spot = spots[id] ?: OverlaySpot()
        val k = s * spot.scale.coerceIn(0.5f, 2f)
        x += spot.dx * dp
        y += spot.dy * dp
        // Wholly inside the safe area (clear of cutouts and bars), however it was placed or moved.
        OverlayPiece(id, title, members, bounds, inside(x, bounds.width * k / 2, room.left, width - room.right),
            inside(y, bounds.height * k / 2, room.top, height - room.bottom), k)
    }

    // The shortcuts, in layout units: sideways beside L and R, upright in a row above the controls.
    val quickSpots: List<Offset> = when {
        quickCount == 0 -> emptyList()
        wide && system == GameSystem.N64 -> {
            val y = lh + shift - 24
            (0 until leftCount).map { Offset(61f + it * 54f, y) } + (0 until quickCount - leftCount).map { Offset(733f + it * 54f, y) }
        }
        wide -> {
            fun side(left: Boolean, n: Int): List<Offset> {
                if (n <= 0) return emptyList()
                val mine = controls.filter { it.group != null && leftSide(it.frame) == left }
                val body = mine.filterNot(::shoulder)
                val main = body.filter { lowers(it.group) }.ifEmpty { body }
                val anchorLeft = main.minOfOrNull { it.frame.left }
                val anchorRight = main.maxOfOrNull { it.frame.right }
                val y = mine.filter(::shoulder).maxOfOrNull { it.frame.bottom }?.plus(42f) ?: 30f
                val outer = if (anchorLeft == null || anchorRight == null) (if (left) 40f else lw - 40f)
                    else if (left) max(30f, anchorLeft + 19) else min(lw - 30f, anchorRight - 19)
                return (0 until n).map { Offset(outer + (if (left) 1 else -1) * it * 54f, y) }
            }
            side(true, leftCount) + side(false, quickCount - leftCount)
        }
        else -> {
            val top = (controls.filter { it.group != null }.minOfOrNull { it.frame.top } ?: (deckTop + lh / 2)) - deckTop
            (0 until quickCount).map { Offset(lw / 2 + (it - (quickCount - 1) / 2f) * 54f, top - 62) }
        }
    }
    val quickSize = 44 * dp
    val quick = quickSpots.mapIndexed { i, at ->
        var x = room.left + at.x * s + if (wide) (if (at.x < lw / 2) 0f else extra) else extra / 2
        var y = room.top + at.y * s + if (wide) 0f else lift
        val slot = quickSlots[i]
        val spot = spots["quick.$slot"] ?: OverlaySpot()
        x += spot.dx * dp
        y += spot.dy * dp
        val size = quickSize * spot.scale.coerceIn(0.5f, 2f)
        OverlayQuick(slot, inside(x, size / 2, room.left, width - room.right), inside(y, size / 2, room.top, height - room.bottom), size)
    }

    // The picture: the whole height sideways; upright, under MENU and above the shortcuts, or above the controls.
    val picture = if (wide) android.graphics.Rect(room.left.toInt(), 0, (width - room.right).toInt(), height.toInt()) else {
        val top = room.top + 50 * dp
        val bottom = quickSpots.firstOrNull()?.let { room.top + it.y * s + lift - 28 * dp }
            ?: (room.top + ((controls.filter { it.group != null }.minOfOrNull { it.frame.top } ?: layout.deck.top) - deckTop) * s + lift - 10 * dp)
        android.graphics.Rect(room.left.toInt(), top.toInt(), (width - room.right).toInt(), max(top + dp, bottom).toInt())
    }
    return FullViewPlan(layout, wide, pieces, quick, picture)
}

/** A centre held so that `half` either side of it stays between `from` and `to` (centred if it can't fit). */
private fun inside(at: Float, half: Float, from: Float, to: Float) = if (to - from <= half * 2) (from + to) / 2 else at.coerceIn(from + half, to - half)

/** The overlay's pictures for a plan, drawn off the main thread; null until they are ready. */
@Composable
fun rememberOverlayArt(plan: FullViewPlan?, system: GameSystem, wii: WiiController?): OverlayArt? {
    val look = TouchControls.look(system)
    val tint = TouchControls.tint(system)
    val art by produceState<OverlayArt?>(null, plan?.drawingKey, look, tint, wii) {
        val p = plan ?: run { value = null; return@produceState }
        val style = overlayStyle(system, look, wii)
        value = withContext(Dispatchers.Default) {
            runCatching { renderOverlay(p.layout, p.pieces, style, !look.consoleButtons, if (look == OverlayLook.Tinted) tint else null) }.getOrNull()
        }
    }
    return art
}

/** A shortcut over the picture: glass, tinted with the overlay when it is. */
@Composable
fun OverlayShortcut(game: Game, quick: OverlayQuick, shortcut: Shortcut, opacity: Float, tint: Color?) {
    with(LocalDensity.current) {
        ShortcutButton(game, shortcut, quick.size.toDp(), Modifier.offset((quick.cx - quick.size / 2).toDp(), (quick.cy - quick.size / 2).toDp()), opacity, tint)
    }
}

// ---- Move overlay buttons --------------------------------------------------------------------------------------------

/**
 * Move overlay buttons, over the paused game, as on the iPhone: touch a part to choose it and drag it anywhere; pinch, or
 * Smaller and Larger, to size it. Upright and sideways are kept apart, for every game on the console. By touch only: a
 * controller has no overlay to place.
 */
@Composable
fun OverlayEditor(game: Game, room: FullViewRoom) {
    val system = game.system
    val wide = room.wide
    var draft by remember(system, wide) { mutableStateOf(TouchControls.spots(system, wide)) }
    var chosen by remember { mutableStateOf<String?>(null) }
    val plan = remember(room, draft) { room.plan(draft) }
    val art = rememberOverlayArt(plan, system, room.wii)
    val density = LocalDensity.current
    val slots = Shortcut.read(Prefs.shortcutSlots)
    fun close() { TouchControls.editing = false }
    BackHandler { close() }
    fun change(id: String, how: (OverlaySpot) -> OverlaySpot) { draft = draft + (id to how(draft[id] ?: OverlaySpot())) }
    fun title(id: String): String {
        plan?.quick?.firstOrNull { it.id == id }?.let { q -> return slots.getOrNull(q.slot)?.takeIf { it != Shortcut.None }?.label ?: "Shortcut ${q.slot + 1} (empty)" }
        return plan?.pieces?.firstOrNull { it.id == id }?.title ?: id
    }
    fun resize(step: Float) = chosen?.let { id -> change(id) { it.copy(scale = (it.scale + step).coerceIn(0.5f, 2f)) } }
    val violet = colours.v
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).pointerInput(plan) {
        val p = plan ?: return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val reach = 6 * density.density
            val hit = p.quick.lastOrNull { it.area.inflate(reach).contains(down.position) }?.id
                ?: p.pieces.lastOrNull { it.area.inflate(reach).contains(down.position) }?.id
            chosen = hit
            if (hit == null) return@awaitEachGesture
            do {
                val event = awaitPointerEvent()
                val pan = event.calculatePan()
                val zoom = event.calculateZoom()
                if (pan != Offset.Zero || zoom != 1f) change(hit) {
                    it.copy(dx = it.dx + pan.x / density.density, dy = it.dy + pan.y / density.density, scale = (it.scale * zoom).coerceIn(0.5f, 2f))
                }
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }) {
        if (plan != null) Canvas(Modifier.fillMaxSize()) {
            art?.let { drawOverlay(plan.pieces, it, 0, Offset.Zero, Offset.Zero) }
            val dash = PathEffect.dashPathEffect(floatArrayOf(6 * density.density, 5 * density.density))
            val boxes = plan.pieces.map { it.id to it.area } + plan.quick.map { it.id to it.area }
            for ((id, area) in boxes) {
                val on = id == chosen
                val r = area.inflate(4 * density.density)
                drawRoundRect(Color.White.copy(alpha = if (on) 0.12f else 0.04f), r.topLeft, r.size, CornerRadius(12 * density.density))
                drawRoundRect(if (on) violet else Color.White.copy(alpha = 0.6f), r.topLeft, r.size, CornerRadius(12 * density.density),
                    style = Stroke(if (on) 2.6f * density.density else 1.3f * density.density, pathEffect = dash))
            }
        }
        plan?.quick?.forEach { q ->
            val shortcut = slots.getOrNull(q.slot) ?: Shortcut.None
            with(density) {
                Box(Modifier.offset((q.cx - q.size / 2).toDp(), (q.cy - q.size / 2).toDp()).size(q.size.toDp())
                    .let { if (shortcut == Shortcut.None) it.border(1.5.dp, Color.White.copy(alpha = 0.6f), CircleShape) else it.glass(q.size.toDp() / 2, 0.3f) },
                    Alignment.Center) {
                    shortcut.icon?.let { Icon(it, null, Modifier.size(q.size.toDp() / 2), Color.White) }
                }
            }
        }
        Column(Modifier.align(if (wide) Alignment.Center else Alignment.TopCenter).padding(top = if (wide) 0.dp else 90.dp, start = 16.dp, end = 16.dp)
            .widthIn(max = 460.dp).glass(18.dp, 0.6f).padding(14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Txt(chosen?.let(::title) ?: "Touch a button to select", 16f, weight = 700, lines = 1)
            Txt("Drag it anywhere. Pinch, or Smaller and Larger, to size it. ${if (wide) "Sideways" else "Upright"} only; turn the device for the other.",
                12f, weight = 500, colour = Wafer.copy(alpha = 0.75f), lines = 3)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Smaller") { resize(-0.1f) }
                Pill("Larger") { resize(0.1f) }
                Pill("Reset") { draft = emptyMap(); chosen = null }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Cancel") { close() }
                Pill("Save") {
                    TouchControls.saveSpots(system, wide, draft)
                    close()
                }
            }
        }
    }
}

// ---- The Touch controls sheet ----------------------------------------------------------------------------------------

/**
 * Touch controls, from the pause menu, as on the iPhone: for this console Console skin or Full-screen overlay; the
 * overlay's look, its opacity and Move overlay buttons, or the skin's colours; haptics; and the shortcuts.
 */
@Composable
fun TouchControlsContent(game: Game, edit: () -> Unit) {
    val system = game.system
    val full = TouchControls.fullView(system)
    val faint = Wafer.copy(alpha = 0.6f)
    Txt(system.label, 14f, weight = 600, colour = faint)
    if (TouchControls.offered(system)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            Choice("Console skin", !full, Modifier.weight(1f)) { TouchControls.setFullView(system, false) }
            Choice("Full-screen overlay", full, Modifier.weight(1f)) { TouchControls.setFullView(system, true) }
        }
    }
    if (full || !TouchControls.offered(system)) {
        val look = TouchControls.look(system)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
            for (each in OverlayLook.entries) Choice(each.label, look == each, Modifier.weight(1f)) { TouchControls.setLook(system, each) }
        }
        if (look == OverlayLook.Tinted) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Txt("Tint", 15f, weight = 600, modifier = Modifier.weight(1f))
            val now = TouchControls.tint(system)
            for (colour in TouchControls.tints(system)) {
                val on = colour == now
                Box(Modifier.size(28.dp).tap(14.dp) { TouchControls.setTint(system, colour) }.background(Color(colour), CircleShape)
                    .border(if (on) 3.dp else 1.dp, Color.White.copy(alpha = if (on) 1f else 0.4f), CircleShape))
            }
        }
        val opacity = TouchControls.opacity(system)
        SliderRow("Button opacity", "${(opacity * 100).toInt()}%", opacity, 0.1f..1f) { TouchControls.setOpacity(system, it) }
        if (TouchControls.offered(system)) LinkRow("Move overlay buttons", "Place and size each button, upright and sideways apart") { edit() }
    } else {
        PickRow("Skin", lookOptions(system), lookFor(system), preview = { LookPreview(system, it) }) { Prefs.setConsoleLook(system, it) }
    }
    ConsoleSkinRow(system)
    SwitchRow("Touch control haptics", "", Prefs.vibration) { Prefs.vibration = it }
    Txt("Shortcuts", 14f, weight = 600, colour = faint, modifier = Modifier.padding(top = 10.dp))
    SwitchRow("Shortcuts under the screen", "", Prefs.shortcutsShown) { Prefs.shortcutsShown = it }
    if (Prefs.shortcutsShown) {
        val slots = Shortcut.read(Prefs.shortcutSlots)
        slots.forEachIndexed { place, shortcut ->
            PickRow("Button ${place + 1}", Shortcut.entries.map { Option(it, it.label) }, shortcut) {
                Prefs.shortcutSlots = Shortcut.write(Shortcut.change(slots, place, it))
            }
        }
    }
    Txt("Built-in skins show these in the bezel under the game picture; the full-screen overlay floats them over it, and Move overlay buttons places and sizes each one.",
        12f, weight = 500, colour = faint)
    if (!system.states) Txt("${system.label} games can't rewind, save states or run faster, so only the Screenshot and Game menu shortcuts appear in them.",
        12f, weight = 500, colour = faint)
}
