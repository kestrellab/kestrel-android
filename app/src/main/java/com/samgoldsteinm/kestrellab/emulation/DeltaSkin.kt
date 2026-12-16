package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import java.io.File

/** A rectangle in a skin's own units (its mapping size), or in pixels once placed. */
data class SkinRect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right get() = x + w
    val bottom get() = y + h
    val cx get() = x + w / 2
    val cy get() = y + h / 2
    val empty get() = w <= 0f || h <= 0f
    fun contains(px: Float, py: Float) = px >= x && px < right && py >= y && py < bottom
    fun contains(other: SkinRect) = other.x >= x && other.y >= y && other.right <= right && other.bottom <= bottom
}

/** Something a skin's button can do besides pressing a game button, by the name info.json gives it. */
enum class DeltaAction(val id: String, val label: String) {
    Menu("menu", "Game menu"),
    QuickSave("quickSave", "Quick save"),
    QuickLoad("quickLoad", "Quick load"),
    ToggleFastForward("toggleFastForward", "Fast forward on or off"),
    FastForward("fastForward", "Fast forward while held"),
    Rewind("rewind", "Rewind");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
}

/** What one of a skin's items does. */
sealed interface DeltaTarget {
    /** Game buttons (libretro's, as in [Pad]), all at once: an "A+B" item presses both. */
    data class Buttons(val bits: Int) : DeltaTarget
    data object Dpad : DeltaTarget
    /** A thumb stick: 0 the left, 1 the right. */
    data class Stick(val index: Int) : DeltaTarget
    data class Action(val action: DeltaAction) : DeltaTarget
}

/** A stick's cap the skin draws itself, and its size in the skin's units. */
class DeltaThumb(val image: File, val w: Float, val h: Float)

/** One of a skin's items: where it is drawn, where it feels a finger (larger by its extended edges), what it does. */
class DeltaItem(val frame: SkinRect, val hit: SkinRect, val target: DeltaTarget, val thumb: DeltaThumb?)

/** One of the DS's screens as a skin places it: `output` on the skin, `input` the part of a 256 × 384 stacked picture. */
class DeltaScreen(val output: SkinRect, val input: SkinRect) {
    val touch get() = input.y >= 192f
    /** The part of melonDS's stacked picture (top above touch screen) this shows, in shares of its width and height. */
    val crop get() = SkinRect(input.x / 256f, input.y / 384f, input.w / 256f, input.h / 384f)
}

/** One representation: a device, a display and an orientation (key "iphone.edgeToEdge.portrait"). */
class DeltaLayout(
    val key: String,
    val image: File,
    val mapW: Float,
    val mapH: Float,
    val items: List<DeltaItem>,
    /** Where the game's picture goes, in the skin's units, when the skin says. */
    val screen: SkinRect?,
    /** The DS's two screens, when the skin places them apart. */
    val dsScreens: List<DeltaScreen>,
    val translucent: Boolean,
) {
    val landscape get() = key.endsWith(".landscape")
    val hasMenu get() = items.any { (it.target as? DeltaTarget.Action)?.action == DeltaAction.Menu }
}

/**
 * A controller skin in the `.deltaskin` format, unpacked: info.json and the images it names. The same reader as the
 * iPhone's (Texel/Skins/DeltaSkin.swift): per-device and per-orientation images, button regions with extended edges,
 * d-pads, thumb sticks, actions, and where the game's screen goes (the DS's two screens apart).
 */
class DeltaSkin(val id: String, val name: String, val systems: List<GameSystem>, val folder: File, val layouts: Map<String, DeltaLayout>) {

    /**
     * The best layout for this device and orientation, or null when the skin has none for that orientation (then the
     * console's own controls are used). A tablet looks for the iPad's first, a phone for the iPhone's; each takes
     * edge-to-edge before standard, as the iPhone does.
     */
    fun layout(landscape: Boolean, tablet: Boolean): DeltaLayout? {
        val orientation = if (landscape) "landscape" else "portrait"
        for (device in if (tablet) listOf("ipad", "iphone") else listOf("iphone", "ipad"))
            for (display in listOf("edgeToEdge", "standard", "splitView"))
                layouts["$device.$display.$orientation"]?.let { return it }
        return null
    }

    /** The picture shown for it in the list: upright, else sideways, else any. */
    fun preview(landscape: Boolean = false, tablet: Boolean = false): DeltaLayout? =
        layout(landscape, tablet) ?: layout(!landscape, tablet) ?: layouts.toSortedMap().values.firstOrNull()

    companion object {
        /** The consoles a skin's gameTypeIdentifier (its last part) is for, as the iPhone reads it. */
        fun systems(gameType: String): List<GameSystem> = when (gameType.lowercase().substringAfterLast('.')) {
            "gba" -> listOf(GameSystem.GameBoyAdvance)
            "gbc" -> listOf(GameSystem.GameBoyColor, GameSystem.GameBoy)
            "gb" -> listOf(GameSystem.GameBoy)
            "nes" -> listOf(GameSystem.Nes)
            "snes" -> listOf(GameSystem.Snes)
            "n64" -> listOf(GameSystem.N64)
            "ds", "nds" -> listOf(GameSystem.Ds)
            "ps1", "psx" -> listOf(GameSystem.Ps1)
            "genesis", "megadrive" -> listOf(GameSystem.Genesis)
            else -> emptyList()
        }

        private val n64 = mapOf("a" to Pad.B, "b" to Pad.Y, "z" to Pad.L2, "l" to Pad.SELECT, "r" to Pad.R2,
            "cUp" to Pad.X, "cDown" to Pad.A, "cLeft" to Pad.L, "cRight" to Pad.R,
            "c-up" to Pad.X, "c-down" to Pad.A, "c-left" to Pad.L, "c-right" to Pad.R)
        private val genesis = mapOf("a" to Pad.Y, "b" to Pad.B, "c" to Pad.A, "x" to Pad.L, "y" to Pad.X, "z" to Pad.R)

        /** A button's name in info.json as the console's libretro button. */
        fun button(name: String, system: GameSystem?): Int? {
            if (system == GameSystem.N64) n64[name]?.let { return it }
            if (system == GameSystem.Genesis) genesis[name]?.let { return it }
            return when (name) {
                "a", "circle" -> Pad.A
                "b", "cross" -> Pad.B
                "x", "triangle" -> Pad.X
                "y", "square" -> Pad.Y
                "l2" -> Pad.L2
                "r2" -> Pad.R2
                "l3" -> Pad.L3
                "r3" -> Pad.R3
                "l", "l1" -> Pad.L
                "r", "r1" -> Pad.R
                "start" -> Pad.START
                "select" -> Pad.SELECT
                "up" -> Pad.UP
                "down" -> Pad.DOWN
                "left" -> Pad.LEFT
                "right" -> Pad.RIGHT
                else -> null
            }
        }

        private fun JsonElement?.obj() = this as? JsonObject
        private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonElement?.number() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull

        private fun box(value: JsonElement?): SkinRect? {
            val d = value.obj() ?: return null
            return SkinRect(d["x"].number() ?: return null, d["y"].number() ?: return null, d["width"].number() ?: return null, d["height"].number() ?: return null)
        }

        /** A file the skin names, only if it is inside its own folder. */
        private fun asset(name: String, folder: File): File? {
            val root = folder.canonicalFile
            val file = File(root, name).canonicalFile
            return file.takeIf { it.path.startsWith(root.path + File.separator) && it.isFile }
        }

        private fun target(inputs: JsonElement?, system: GameSystem?): DeltaTarget? {
            if (inputs is JsonObject) {
                val up = inputs["up"].text()?.lowercase() ?: return null
                if (inputs["left"] == null) return null
                if ("stick" in up) return DeltaTarget.Stick(if ("right" in up) 1 else 0)
                return DeltaTarget.Dpad
            }
            val names = (inputs as? JsonArray)?.mapNotNull { it.text() } ?: return null
            val first = names.firstOrNull() ?: return null
            DeltaAction.of(first)?.let { return DeltaTarget.Action(it) }
            val bits = names.mapNotNull { button(it, system) }.fold(0) { all, bit -> all or bit }
            return if (bits == 0) null else DeltaTarget.Buttons(bits)
        }

        /** Reads an unpacked skin folder. Null when info.json is missing, isn't JSON, or has no usable layout. */
        fun load(folder: File): DeltaSkin? {
            val info = runCatching { Json.parseToJsonElement(File(folder, "info.json").readText()) }.getOrNull().obj() ?: return null
            val name = info["name"].text() ?: return null
            val gameType = info["gameTypeIdentifier"].text() ?: return null
            val representations = info["representations"].obj() ?: return null
            val systems = systems(gameType)
            val system = systems.firstOrNull()
            val layouts = mutableMapOf<String, DeltaLayout>()
            for ((device, displays) in representations) for ((display, orientations) in displays.obj() ?: continue) {
                for ((orientation, value) in orientations.obj() ?: continue) {
                    val layout = value.obj() ?: continue
                    val assets = layout["assets"].obj() ?: continue
                    val image = listOf("resizable", "large", "medium", "small").firstNotNullOfOrNull { size -> assets[size].text()?.let { asset(it, folder) } } ?: continue
                    val size = layout["mappingSize"].obj() ?: continue
                    val mapW = size["width"].number() ?: continue
                    val mapH = size["height"].number() ?: continue
                    if (mapW <= 0f || mapH <= 0f) continue
                    val shared = layout["extendedEdges"].obj()
                    val items = (layout["items"] as? JsonArray).orEmpty().mapNotNull { element ->
                        val item = element.obj() ?: return@mapNotNull null
                        val frame = box(item["frame"]) ?: return@mapNotNull null
                        val does = target(item["inputs"], system) ?: return@mapNotNull null
                        // Extended edges enlarge where it feels a finger beyond the drawn button: the layout's, each side
                        // replaced by the item's own where it gives one.
                        val own = item["extendedEdges"].obj()
                        fun side(key: String) = own?.get(key).number() ?: shared?.get(key).number() ?: 0f
                        val top = side("top"); val bottom = side("bottom"); val left = side("left"); val right = side("right")
                        val hit = SkinRect(frame.x - left, frame.y - top, frame.w + left + right, frame.h + top + bottom)
                        val thumb = item["thumbstick"].obj()?.let { spec ->
                            val file = spec["name"].text()?.let { asset(it, folder) } ?: return@let null
                            val w = spec["width"].number() ?: return@let null
                            val h = spec["height"].number() ?: return@let null
                            if (w > 0f && h > 0f) DeltaThumb(file, w, h) else null
                        }
                        DeltaItem(frame, hit, does, thumb)
                    }
                    val screens = (layout["screens"] as? JsonArray).orEmpty().mapNotNull { it.obj() }
                    val screen = box(layout["gameScreenFrame"]) ?: screens.firstOrNull()?.let { box(it["outputFrame"]) }
                    val dsScreens = if (GameSystem.Ds !in systems) emptyList() else screens.mapNotNull { item ->
                        val input = box(item["inputFrame"]) ?: return@mapNotNull null
                        val output = box(item["outputFrame"]) ?: return@mapNotNull null
                        // Each a whole or part of one of the two 256 × 192 screens.
                        if (input.empty || output.empty || !SkinRect(0f, if (input.y >= 192f) 192f else 0f, 256f, 192f).contains(input)) null
                        else DeltaScreen(output, input)
                    }
                    val key = "$device.$display.$orientation"
                    layouts[key] = DeltaLayout(key, image, mapW, mapH, items, screen, dsScreens,
                        (layout["translucent"] as? JsonPrimitive)?.booleanOrNull ?: false)
                }
            }
            if (layouts.isEmpty()) return null
            return DeltaSkin(folder.name, name, systems, folder, layouts)
        }
    }
}
