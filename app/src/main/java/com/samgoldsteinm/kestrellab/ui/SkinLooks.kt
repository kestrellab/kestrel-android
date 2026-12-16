package com.samgoldsteinm.kestrellab.ui

import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.WiiController
import com.samgoldsteinm.kestrellab.library.GameSystem

/*
 * Every look a console skin can take, as the iPhone app offers them: the console's own colours, the other colours it came
 * in, solid colours, translucent shells, the older themes, Kestrel's palettes and Kestrel's colours (metals and
 * translucent plastics among them). Each is the console's own drawn controller in other colours, so every console gets
 * every shared one. Glass buttons over the picture are Full view's Clear look now (FullView.kt); an older build's glass
 * choice counts as Full view.
 */

const val LOOK_CONSOLE = "console"
const val LOOK_GLASS = "glass"

/** One choice in the Look setting: its saved id, its name, and what kind of look it is. */
class LookChoice(val id: String, val name: String, val detail: String)

/** The colours one look lays over a console's own controller. */
private class LookPalette(val shell: Long, val deep: Long, val dpad: Long, val face: Long, val text: Long, val key: Long, val label: Long,
                      val stick: Long, val clear: Boolean = false)

/** The older themes. The iPhone's teal-on-black one is named after its old app; here it is Teal Night. */
private val older = listOf(
    Triple("duo", "Graphite", LookPalette(0x2C4152, 0x111B25, 0x425768, 0x9BD8E6, 0x11232C, 0x405361, 0xD7E6EE, 0x425768)),
    Triple("teal-night", "Teal Night", LookPalette(0x1B1C22, 0x060608, 0x2E3038, 0x59D0CA, 0x0D2B2A, 0x2E3038, 0xC9CBD3, 0x2E3038)),
    Triple("midnight", "Midnight", LookPalette(0x1E2231, 0x07080D, 0x2B3044, 0x5B5BF0, 0xFFFFFF, 0x2B3044, 0xC5C9DC, 0x2B3044)),
    Triple("clear", "Clear", LookPalette(0x7A7F8A, 0x2F323A, 0x2E2C34, 0x2E2C34, 0xE6E1EE, 0x2E2C34, 0xEEE8F8, 0x3A3842, clear = true)),
    Triple("sorbet", "Sorbet", LookPalette(0xFF8FB6, 0xE2588E, 0x0E5F68, 0x17A5A8, 0xFFFFFF, 0x0E5F68, 0xFFFFFF, 0x0E5F68)),
)

/** Kestrel's four palettes. */
private val palettes = listOf(
    Triple("ember", "Ember", LookPalette(0xD9482B, 0x7A1A12, 0x2A0E0B, 0xFFC46B, 0x4A1406, 0x2A0E0B, 0xFFE9D6, 0x2A0E0B)),
    Triple("glacier", "Glacier", LookPalette(0xDCEFFA, 0x9CC6E4, 0x2D4A63, 0x2D4A63, 0xDCEFFA, 0x3A5A75, 0x1E3448, 0x2D4A63)),
    Triple("plum", "Plum", LookPalette(0x7B2D6B, 0x3A0F35, 0x24081F, 0xF2A7D8, 0x4A1240, 0x24081F, 0xF7DDF0, 0x24081F)),
    Triple("moss", "Moss", LookPalette(0x6E7B3A, 0x3B4420, 0x1E2310, 0xE3D9A6, 0x3B4420, 0x1E2310, 0xF0ECD2, 0x262C15)),
)

/** Kestrel's colours: gradients, neon, metals and translucent plastics. */
private class KestrelColour(val id: String, val name: String, val light: Long, val deep: Long, val dpad: Long, val face: Long, val faceText: Long,
                            val label: Long, val stick: Long? = null, val metallic: Boolean = false, val resin: Boolean = false)

private val kestrelColours = listOf(
    KestrelColour("kc-wing", "Kestrel Wing", 0x46E3CC, 0x8466F2, 0x251650, 0x5534C4, 0xF1ECFF, 0x170E3A),
    KestrelColour("kc-ember", "Ember Glow", 0xFFB347, 0xE2476F, 0x3A1324, 0xFFF0DA, 0x7A1E36, 0x3A0E1E),
    KestrelColour("kc-lagoon", "Lagoon", 0x6AD4F7, 0x3F74E0, 0x0C1D3F, 0x0F2553, 0xA9E8FF, 0x0A1838),
    KestrelColour("kc-berry", "Berry Fizz", 0xF27BB0, 0xA052C4, 0x37103F, 0xFFE2EF, 0x6A2386, 0x2A0A33),
    KestrelColour("kc-mint", "Mint Chip", 0xBDF5DC, 0x52C7A2, 0x2D201B, 0x3A2A23, 0xCDF7E5, 0x123A2E),
    KestrelColour("kc-hivis", "Hi-Vis", 0xDDFF45, 0x86CC24, 0x141619, 0x15171A, 0xD9FF3B, 0x15200A),
    KestrelColour("kc-gold", "Gold Leaf", 0xF4D88E, 0xB58D3E, 0x1D1911, 0x17150F, 0xEBCB72, 0x2A1F0A, metallic = true),
    KestrelColour("kc-silver", "Silver", 0xF0F2F6, 0x9AA1AC, 0x2A2D34, 0x2B2E35, 0xE8EBF0, 0x1E2128, metallic = true),
    KestrelColour("kc-gunmetal", "Gunmetal", 0x5E6570, 0x22262D, 0x111317, 0x14161A, 0x2EE6C5, 0xE8EBF0, metallic = true),
    KestrelColour("kc-glow", "Glow in the Dark", 0xD4FBB6, 0x7CCB5C, 0x8CCB70, 0xB2E894, 0x1E4A1B, 0x173D15, stick = 0x9AD67E, resin = true),
    KestrelColour("kc-atomic", "Atomic Violet", 0x8A55DA, 0x3E1A80, 0x2C2240, 0x372A52, 0xEBE0FF, 0xF4F0FF, resin = true),
    KestrelColour("kc-glacier", "Glacier Ice", 0xA6E1F8, 0x3D93CC, 0x1D5A85, 0xEAF8FF, 0x1A5480, 0x0C2D47, resin = true),
)

/** Solid colours: the Game Boy Color and Advance came in them, and the DS. */
private val solids = listOf(Triple("Teal", 0x39BFAFL, 0x087977L), Triple("Blue", 0x538CE1L, 0x244C99L), Triple("Purple", 0xA17ADDL, 0x61429EL))
private val solidSystems = setOf(GameSystem.GameBoyAdvance, GameSystem.GameBoyColor, GameSystem.Ds)

/** Translucent shells, offered on every console: vivid resin, deep at the rim. */
private val crystals = listOf(Triple("Teal", 0x16C4BBL, 0x06636BL), Triple("Purple", 0x9A2EFFL, 0x4A0CA6L), Triple("Blue", 0x3478FFL, 0x1336A8L))

/** What the iPhone calls each console's own look. */
fun originalLookName(system: GameSystem): String = when (system) {
    GameSystem.Dreamcast, GameSystem.GameBoy, GameSystem.Ps1, GameSystem.N64, GameSystem.Sg1000, GameSystem.Supervision, GameSystem.MegaDuck -> "Classic Gray"
    GameSystem.GameBoyAdvance, GameSystem.GameCube -> "Indigo"
    GameSystem.GameBoyColor -> "Grape"
    GameSystem.Genesis, GameSystem.SegaCd, GameSystem.Saturn, GameSystem.Ps2, GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.Lynx,
    GameSystem.Jaguar, GameSystem.VirtualBoy, GameSystem.NeoGeoPocket, GameSystem.ColecoVision, GameSystem.Atari5200, GameSystem.Atari7800 -> "Carbon Black"
    GameSystem.PcEngine -> "Classic White"
    GameSystem.Atari2600, GameSystem.ChannelF -> "Wood Grain"
    GameSystem.WonderSwan -> "Pearl White"
    GameSystem.NeoGeo, GameSystem.Arcade, GameSystem.Naomi, GameSystem.Atomiswave -> "Arcade Stick"
    GameSystem.NeoGeoCd -> "CD Pad"
    GameSystem.Wii -> "Porcelain White"
    GameSystem.Nes -> "Classic Two-Tone"
    GameSystem.Snes -> "Lavender"
    GameSystem.Ds -> "Platinum"
    GameSystem.Psp, GameSystem.Vita, GameSystem.WiiU -> "Piano Black"
    GameSystem.N3ds -> "Aqua Blue"
    GameSystem.Intellivision -> "Classic Gold"
    GameSystem.PokemonMini -> "Blue"
    GameSystem.Msx -> "Joystick"
    GameSystem.Odyssey2, GameSystem.SuperGrafx -> "Classic Black"
    GameSystem.GameAndWatch -> "Silver"
    GameSystem.Vectrex -> "Vectrex Black"
    GameSystem.SuperCassetteVision -> "Classic Red"
    GameSystem.Pico8 -> "PICO-8"
    GameSystem.Tic80 -> "TIC-80"
    GameSystem.Wasm4 -> "WASM-4"
    GameSystem.LowResNx -> "LowRes NX"
    GameSystem.Arduboy -> "Arduboy"
    GameSystem.Uzebox -> "Uzebox"
    GameSystem.Chip8 -> "COSMAC"
    GameSystem.Vmu -> "VMU White"
    GameSystem.MicroW8 -> "MicroW8"
    GameSystem.GameTank -> "GameTank"
    // The iPhone has no Xbox skin; this is our own.
    GameSystem.Xbox -> "Charcoal"
    else -> "Classic"
}

/** Other colours the console itself came in, as the iPhone offers them. */
private fun variants(system: GameSystem): List<Pair<LookChoice, (SkinStyle) -> SkinStyle>> = when (system) {
    GameSystem.Snes -> listOf(LookChoice("four-colour", "Four Colours", "The Japanese and European pad: lighter grey, four coloured buttons") to { s: SkinStyle ->
        s.copy(shell = intArrayOf(c(0xDCDBDF), c(0xBEBDC3)),
            faceFill = mapOf("A" to c(0xD0313B), "B" to c(0xE9BE2E), "X" to c(0x2C4FB5), "Y" to c(0x23934A)),
            faceInk = listOf("A", "B", "X", "Y").associateWith { c(0xFFFFFF) })
    })
    GameSystem.N3ds -> {
        val purple = { s: SkinStyle ->
            s.copy(shell = intArrayOf(c(0x7C4FE2), c(0x3F2190)), dpad = c(0x241F2E), face = c(0x241F2E), faceText = c(0xEDE6FF), key = c(0x2B2537),
                keyText = c(0xEDE6FF), label = c(0xEAE1FF), stick = c(0x2C2735), rgbLights = true)
        }
        listOf(LookChoice("rgb-purple", "Purple RGB", "Purple, with a ring of rainbow light round the Circle Pad") to purple,
            LookChoice("rgb-blue", "Blue RGB", "Blue, with a ring of rainbow light round the Circle Pad") to { s: SkinStyle ->
                purple(s).copy(shell = intArrayOf(c(0x3F7FEE), c(0x1C3FA6)), label = c(0xE3ECFF))
            })
    }
    GameSystem.WiiU -> listOf(LookChoice("matte-white", "Matte White", "The white GamePad") to { s: SkinStyle ->
        s.copy(shell = intArrayOf(c(0xF5F6F8), c(0xDADCE1)), dpad = c(0xEEEFF2), face = c(0xF3F4F6), faceText = c(0x8A8F99), key = c(0xF3F4F6),
            keyText = c(0x8A8F99), label = c(0x8A8F99), stick = c(0xF4F5F7))
    })
    else -> emptyList()
}

/**
 * The choices in the Look setting. With a console, all of that console's own (its other colours and solid colours too);
 * without one, for Settings, the ones every console has.
 */
fun lookChoices(system: GameSystem?): List<LookChoice> {
    val list = mutableListOf<LookChoice>()
    list += if (system == null) LookChoice(LOOK_CONSOLE, "The console's own", "Each console in its own colours")
        else LookChoice(LOOK_CONSOLE, originalLookName(system), "The console's own colours")
    if (system != null) {
        list += variants(system).map { it.first }
        if (system in solidSystems) list += solids.map { LookChoice("solid-${it.first.lowercase()}", it.first, "Solid colour") }
    }
    list += crystals.map { LookChoice("clear-${it.first.lowercase()}", "Translucent ${it.first}", "See-through coloured plastic") }
    list += older.map { LookChoice(it.first, it.second, "Older theme") }
    list += palettes.map { LookChoice(it.first, it.second, "Kestrel palette") }
    list += kestrelColours.map {
        LookChoice(it.id, it.name, when { it.metallic -> "Kestrel colour · metal"; it.resin -> "Kestrel colour · translucent"; else -> "Kestrel colour" })
    }
    return list
}

fun lookOptions(system: GameSystem?) = lookChoices(system).map { Option(it.id, it.name, it.detail) }

/** The look in use for a console: its own choice from a game's settings, or the one in Settings. Ids saved by older builds still match. */
fun lookFor(system: GameSystem): String {
    val chosen = (Prefs.consoleLook(system) ?: Prefs.padLook).lowercase()
    return if (lookChoices(system).any { it.id == chosen }) chosen else LOOK_CONSOLE
}

/** A deep shade of a cap's colour for letters on pale caps, a pale one on dark caps. */
private fun inkOn(cap: Int) = if (luminance(cap) > 0.55f) mix(cap, c(0x000000), 0.72f) else mix(cap, c(0xFFFFFF), 0.88f)

/** The colours of `system`'s skin in the look `id`. Null for the glass buttons. */
fun skinStyle(system: GameSystem, id: String, wii: WiiController? = null): SkinStyle? {
    if (id == LOOK_GLASS) return null
    val console = originalStyle(system)
    if (id == LOOK_CONSOLE) return console
    // Only the console's own look has the Dreamcast's coloured buttons; every other look keeps its own.
    val own = if (system == GameSystem.Dreamcast) console.copy(faceFill = emptyMap(), faceInk = emptyMap()) else console
    val faces = skinSpec(system, wii)?.faces.orEmpty()
    variants(system).firstOrNull { it.first.id == id }?.let { return it.second(own) }
    if (id.startsWith("solid-") || id.startsWith("clear-")) {
        val clear = id.startsWith("clear-")
        val colour = (if (clear) crystals else solids).firstOrNull { it.first.lowercase() == id.substringAfter('-') } ?: return own
        val light = c(colour.second)
        var style = own.copy(shell = intArrayOf(light, c(colour.third)), translucent = clear,
            // Printing on the shell must read against it: dark ink on light plastic, white on deep colours.
            label = if (clear) c(0xEEE8F8) else if (luminance(light) < 0.55f) c(0xFFFFFF) else c(0x141A30))
        if (clear) {
            // Charcoal buttons with pale lettering, as on the crystal shells; letters on the caps (the Super NES keeps
            // them on its plate). Buttons with their own colours keep them.
            val charcoal = c(0x3A3542)
            val letter = c(0xE6E1EE)
            style = style.copy(outside = system == GameSystem.Snes, dpad = charcoal, key = charcoal, keyText = letter, stick = c(0x4A4553),
                face = charcoal, faceText = letter)
            if (system == GameSystem.Genesis || system == GameSystem.SegaCd) {
                // The cross and the buttons moulded in the shell's own colour, a little lighter than the pod.
                val moulded = mix(c(colour.third), light, 0.3f)
                style = style.copy(dpad = moulded, face = moulded)
            }
        }
        return style
    }
    (older + palettes).firstOrNull { it.first == id }?.let { (_, _, p) ->
        val fill = mutableMapOf<String, Int>()
        val ink = mutableMapOf<String, Int>()
        for (face in faces) {
            fill[face.label] = c(p.face)
            ink[face.label] = c(p.text)
        }
        if (system == GameSystem.Snes) {
            // Two tones, as on the Super NES pad: X and Y pale, A and B deep, in the theme's colour.
            for (label in listOf("X", "Y")) {
                fill[label] = mix(c(p.face), c(0xFFFFFF), if (p.clear) 0.38f else 0.45f)
                ink[label] = mix(c(p.face), c(0x000000), 0.45f)
            }
            for (label in listOf("A", "B")) {
                fill[label] = mix(c(p.face), c(0x000000), if (p.clear) 0.05f else 0.18f)
                ink[label] = c(0xFFFFFF)
            }
        }
        return own.copy(shell = intArrayOf(c(p.shell), c(p.deep)), dpad = c(p.dpad), face = c(p.face), faceText = c(p.text), key = c(p.key),
            keyText = c(0xFFFFFF), label = c(p.label), stick = c(p.stick), faceFill = fill, faceInk = ink, original = false, translucent = p.clear)
    }
    kestrelColours.firstOrNull { it.id == id }?.let { k ->
        val dpad = c(k.dpad)
        val face = c(k.face)
        val text = c(k.faceText)
        val fill = mutableMapOf<String, Int>()
        val ink = mutableMapOf<String, Int>()
        for (button in faces) {
            fill[button.label] = face
            // PlayStation shapes keep their own colours on dark caps, where they read.
            if (button.symbol != null && button.ink != null && luminance(face) < 0.3f) continue
            ink[button.label] = text
        }
        if (system == GameSystem.Snes) {
            val pale = mix(face, c(0xFFFFFF), 0.35f)
            val dark = mix(face, c(0x000000), 0.22f)
            for (label in listOf("X", "Y")) { fill[label] = pale; ink[label] = inkOn(pale) }
            for (label in listOf("A", "B")) { fill[label] = dark; ink[label] = inkOn(dark) }
        }
        return own.copy(shell = intArrayOf(c(k.light), c(k.deep)), dpad = dpad, face = face, faceText = text, key = dpad, keyText = inkOn(dpad),
            stick = k.stick?.let { c(it) } ?: dpad, label = c(k.label), outside = false, faceFill = fill, faceInk = ink, original = false,
            translucent = k.resin, metallic = k.metallic)
    }
    return own
}
