package com.samgoldsteinm.kestrellab.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.max

/**
 * Every console skin, sideways and upright, on a phone's and a tablet's shape: no two controls touch, none runs into the
 * screen's bezel, and none goes off the housing. Each control is measured as it is drawn: its cap and the hole or well
 * round it.
 */
class SkinLayoutTest {
    /** A drawn control's outline: a circle, or a box. */
    private class Shape(val name: String, val circle: Boolean, val box: Rect) {
        val r get() = box.width / 2
        fun gap(o: Shape): Float = when {
            circle && o.circle -> hypot(box.center.x - o.box.center.x, box.center.y - o.box.center.y) - r - o.r
            circle -> boxGap(o.box, box.center.x, box.center.y) - r
            o.circle -> boxGap(box, o.box.center.x, o.box.center.y) - o.r
            else -> {
                val dx = max(max(box.left - o.box.right, o.box.left - box.right), 0f)
                val dy = max(max(box.top - o.box.bottom, o.box.top - box.bottom), 0f)
                if (dx == 0f && dy == 0f) -minOf(box.right - o.box.left, o.box.right - box.left, box.bottom - o.box.top, o.box.bottom - box.top)
                else hypot(dx, dy)
            }
        }
        private fun boxGap(b: Rect, x: Float, y: Float): Float {
            val dx = max(max(b.left - x, x - b.right), 0f)
            val dy = max(max(b.top - y, y - b.bottom), 0f)
            return hypot(dx, dy)
        }
    }

    private fun shapes(l: SkinLayout): List<Shape> = l.controls.map { c ->
        val f = c.frame
        val name = "${c.part}${if (c.label.isNotEmpty()) " " + c.label else ""}"
        // The Game Boy Advance's rockers are drawn along the top of their touch areas.
        if (c.part == SkinPart.Key && l.kind == SkinKind.Gba && l.wide && (c.group == SkinGroup.LeftShoulders || c.group == SkinGroup.RightShoulders))
            return@map Shape(name, false, Rect(f.center.x - f.width * 0.4f, f.top + 11, f.center.x + f.width * 0.4f, f.top + 41))
        when (c.part) {
            // The d-pad's round well, and the stick's gate.
            SkinPart.Dpad -> {
                val r = f.width * when (l.kind) { SkinKind.GameCube -> 0.62f; SkinKind.Wii -> 0.52f; else -> 0.58f }
                Shape(name, true, Rect(f.center.x - r, f.center.y - r, f.center.x + r, f.center.y + r))
            }
            SkinPart.Stick -> Shape(name, true, f)
            // A face button's hole round it.
            SkinPart.Face -> if (kotlin.math.abs(f.width - f.height) < 1f) Shape(name, true, f.inflate(2.2f)) else Shape(name, false, f.inflate(2.2f))
            else -> if (kotlin.math.abs(f.width - f.height) < 1f && (c.group == SkinGroup.Keys || c.part == SkinPart.Swap)) Shape(name, true, f)
                else Shape(name, false, f)
        }
    }

    @Test fun controlsKeepClear() = keepClear(GameSystem.entries)

    /** The same with PokeDaisy's companion keys, DAISY and QUICK, on the Game Boy, Color and GBA: each housing has both. */
    @Test fun companionKeysKeepClear() {
        com.samgoldsteinm.kestrellab.emulation.PokeDaisy.testKeys = true
        try {
            keepClear(com.samgoldsteinm.kestrellab.emulation.PokeDaisy.systems.toList()) { l, where ->
                listOf("DAISY", "QUICK").filter { label -> l.controls.none { it.label == label } }.map { "$where: no $it" }
            }
        } finally {
            com.samgoldsteinm.kestrellab.emulation.PokeDaisy.testKeys = false
        }
    }

    private fun keepClear(systems: List<GameSystem>, also: (SkinLayout, String) -> List<String> = { _, _ -> emptyList() }) {
        val problems = mutableListOf<String>()
        val screens = listOf("phone sideways" to Size(2340f, 1080f), "tablet sideways" to Size(2560f, 1600f),
            "phone upright" to Size(1080f, 2340f), "tablet upright" to Size(1600f, 2560f))
        for (system in systems) for (wii in if (system == GameSystem.Wii) WiiController.entries else listOf(null)) {
            for ((screen, size) in screens) {
                val l = skinLayout(system, size.width > size.height, size, null, wii) ?: continue
                val where = "${system.name}${wii?.let { " $it" } ?: ""}, $screen"
                val all = shapes(l)
                problems += also(l, where)
                for (i in all.indices) for (j in i + 1 until all.size) {
                    val a = all[i]
                    val b = all[j]
                    // The GameCube's beans are measured round A by their own shape.
                    if (l.kind == SkinKind.GameCube && a.name.startsWith("Face") && b.name.startsWith("Face")) continue
                    val gap = a.gap(b)
                    if (gap < 3f) problems += "$where: ${a.name} and ${b.name} ${if (gap < 0) "overlap" else "are $gap apart"} (${a.box} and ${b.box})"
                }
                val window = l.window
                if (window != null) {
                    val lens = window.inflate(12f)
                    val lensShape = Shape("screen", false, lens)
                    for (s in all) if (s.gap(lensShape) < 2f && !(l.fullWidthBezel && s.name.startsWith("Key") && s.name.length <= 5))
                        problems += "$where: ${s.name} runs into the screen (${s.box} and ${lens})"
                }
                // KESTREL: on the housing, clear of its rim, the screen and every control. Its width is measured as the
                // heavy letters set it, about three letter heights either side of its centre.
                val spot = l.stampSpot((if (l.wide) 17f else 21f) * 3f, if (l.wide) 17f else 21f)
                val letters = (if (l.wide) 17f else 21f) * spot.scale
                val sx = spot.x
                val sy = spot.y
                val rules = spot.rules
                val reach = letters * 3f + if (rules) 22f else 0f
                val name = Rect(sx - reach, sy - letters * 0.55f, sx + reach, sy + letters * 0.55f)
                if (name.left < 16 || name.right > l.size.width - 16 || name.top < 8 || name.bottom > l.size.height - 8)
                    problems += "$where: KESTREL goes onto the housing's rim ($name in ${l.size})"
                window?.let { if (it.inflate(12f).overlaps(name)) problems += "$where: KESTREL runs into the screen ($name and $it)" }
                for (c in l.controls) if (c.frame.inflate(6f).overlaps(name))
                    problems += "$where: KESTREL touches ${c.part} ${c.label} ($name and ${c.frame})"
                for (s in all) {
                    // The 3DS's side tabs are flush with the housing's edges.
                    if (l.fullWidthBezel && s.name.startsWith("Key") && s.name.length <= 5) continue
                    val b = s.box
                    if (b.left < 2 || b.top < 2 || b.right > l.size.width - 2 || b.bottom > l.size.height - 2)
                        problems += "$where: ${s.name} goes off the housing (${b.left}, ${b.top}, ${b.right}, ${b.bottom} in ${l.size})"
                }
            }
        }
        assertTrue("${problems.size} problems:\n" + problems.joinToString("\n"), problems.isEmpty())
    }
}
