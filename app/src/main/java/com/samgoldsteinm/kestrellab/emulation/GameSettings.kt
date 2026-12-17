package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.GameSystem.*
import java.util.Locale
import org.json.JSONObject

// What the player can choose about how games are shown and played, named as in the iPhone app. Settings holds a default
// for every game; a game's own choice, when it has one, wins.

/** A retro look drawn over the picture (cpp/effects.h, in this order). */
enum class ScreenEffect(val label: String, val detail: String) {
    None("No effect", "The game's pixels as they are."),
    Lcd("LCD grid", "The fine grid between the pixels of a handheld's screen."),
    Crt("CRT", "A tube TV: scanlines, a colour mask, a soft glow and a slight curve."),
    Scanlines("Scanlines", "Flat scanlines and a light mask. The lightest on the battery."),
    GameBoyGreen("Game Boy green", "The original Game Boy's four shades of green, with its dot grid."),
    SoftLcd("Soft LCD", "An early handheld screen: moving things leave a faint trail, under a light grid."),
    ArcadeCrt("Arcade CRT", "An arcade monitor: deeper curve, rounded corners, strong scanlines and a stripe mask.");

    /** Game Boy green is for the Game Boy family, the soft LCD for handhelds, the arcade CRT for TV consoles. */
    fun suits(system: GameSystem) = supports(system) && when (this) {
        GameBoyGreen -> system in gameBoyFamily
        SoftLcd -> system in handhelds
        ArcadeCrt -> system in televisions
        else -> true
    }

    companion object {
        val gameBoyFamily = setOf(GameBoy, GameBoyColor, GameBoyAdvance)
        fun choices(system: GameSystem) = entries.filter { it.suits(system) }
        fun choices(group: Set<GameSystem>) = entries.filter { effect -> group.any { effect.suits(it) } }
        val handhelds = setOf(GameBoy, Lynx, GameGear, GameBoyColor, NeoGeoPocket, WonderSwan, GameBoyAdvance, Ds, PokemonMini, GameAndWatch,
            Supervision, MegaDuck, Arduboy, Vmu, Psp)
        val televisions = setOf(Atari2600, Nes, Sg1000, MasterSystem, Snes, PcEngine, SuperGrafx, Genesis, SegaCd, Jaguar, NeoGeo, NeoGeoCd, Intellivision, ColecoVision,
            Atari5200, Atari7800, ChannelF, Odyssey2, SuperCassetteVision, Uzebox, CreatiVision, MyVision, Ps1, N64, Saturn)

        fun supports(system: GameSystem) = system in handhelds || system in televisions
        fun default(system: GameSystem) = when (system) {
            in handhelds -> Prefs.handheldEffect
            in televisions -> Prefs.televisionEffect
            else -> None
        }.takeIf { it.suits(system) } ?: None
    }
}

enum class PictureShape(val label: String, val detail: String, val ratio: Float) {
    Original("Original", "The shape the console gave it.", 0f),
    Standard("4:3", "", 4f / 3),
    Wide("16:9", "", 16f / 9),
    Fill("Fill screen", "Pulled out to the whole screen, whatever its shape.", -1f),
}

/** How the picture fills its space while the touch buttons show. The DS's and 3DS's two screens keep their own layout. */
enum class TouchPicture(val label: String, val detail: String) {
    Fit("Fit", "The whole picture in its own shape, with bars where it doesn't reach."),
    Fill("Fill", "Fills the space; the picture's edges are cut off."),
    Stretch("Stretch", "Fills the space; the picture is pulled out of shape.");

    companion object { fun supports(system: GameSystem) = !system.twoScreens }
}

/** How much sound is kept ready ahead of the speaker. */
enum class SoundLatency(val label: String, val detail: String, val milliseconds: Int) {
    Automatic("Automatic", "Right for most devices", 0),
    Low("Low", "About 40 ms", 40),
    Medium("Medium", "About 60 ms", 60),
    High("High", "About 90 ms", 90),
    VeryHigh("Very high", "About 130 ms", 130),
}

/** Hides the lag a game builds in between a press and the picture, by playing a frame or two ahead out of sight. */
enum class RunAhead(val label: String) {
    Off("Off"), One("1 frame"), Two("2 frames");

    companion object {
        /** Consoles light enough for it, whose emulators go back to exactly where they were (the self-test compares). */
        val systems = setOf(Nes, Snes, Genesis, GameBoy, GameBoyColor, GameBoyAdvance, Ds, Sg1000, MasterSystem, GameGear, PcEngine, Atari2600, Lynx,
            NeoGeoPocket, WonderSwan, VirtualBoy, Atari7800, Atari5200, PokemonMini, Msx)
    }
}

/** The language a game is told the console is set to, on the consoles that had such a setting. */
enum class GameLanguage(val label: String, private val code: String) {
    English("English", "en"), Japanese("日本語", "ja"), French("Français", "fr"), German("Deutsch", "de"), Italian("Italiano", "it"), Spanish("Español", "es");

    companion object {
        /** The emulator's option, and its word for each language. */
        private fun option(system: GameSystem): Pair<String, Map<GameLanguage, String>>? = when (system) {
            Ds -> "melonds_language" to entries.associateWith { it.name }
            NeoGeoPocket -> "ngp_language" to mapOf(English to "english", Japanese to "japanese")
            WonderSwan -> "wswan_language" to mapOf(English to "english", Japanese to "japanese")
            Dreamcast -> "reicast_language" to entries.associateWith { it.name }
            Saturn -> "beetle_saturn_autortc_lang" to entries.associateWith { it.name.lowercase() }
            Psp -> "ppsspp_language" to entries.associateWith { it.name }
            Wii -> "dolphin_language" to mapOf(English to "1", Japanese to "0", German to "2", French to "3", Spanish to "4", Italian to "5")
            GameCube -> "dolphin_language" to mapOf(English to "1", German to "2", French to "3", Spanish to "4", Italian to "5")
            N3ds -> "citra_language_value" to entries.associateWith { it.name }
            // The console's language numbers, which our core patches pass on (cemu-0003, vita3k-0003), as the iPhone sets them.
            WiiU -> "cemu_language" to mapOf(English to "1", Japanese to "0", French to "2", German to "3", Italian to "4", Spanish to "5")
            Vita -> "vita3k_language" to mapOf(English to "1", Japanese to "0", French to "2", Spanish to "3", German to "4", Italian to "5")
            else -> null
        }

        fun choices(system: GameSystem): List<GameLanguage> = option(system)?.second?.keys?.toList().orEmpty()

        /** The device's own language where the console has it, else English. */
        fun automatic(): GameLanguage = entries.firstOrNull { it.code == Locale.getDefault().language } ?: English

        fun used(system: GameSystem, own: GameLanguage?): GameLanguage =
            listOf(own, Prefs.language, automatic()).firstOrNull { it != null && it in choices(system) } ?: English

        fun options(system: GameSystem, own: GameLanguage?): Map<String, String> =
            option(system)?.let { (key, words) -> mapOf(key to words.getValue(used(system, own))) }.orEmpty()
    }
}

/** How finely the consoles that draw in 3D make their picture. The first is the console's own; the iPhone app offers the same. */
object Resolution {
    private val known = mapOf(N64 to ("mupen64plus-43screensize" to listOf("320x240", "640x480", "960x720", "1280x960")),
        Dreamcast to ("reicast_internal_resolution" to listOf("640x480", "1280x960", "1920x1440")),
        Psp to ("ppsspp_internal_resolution" to listOf("480x272", "960x544", "1440x816")),
        GameCube to ("dolphin_efb_scale" to listOf("1", "2", "3", "4")), Wii to ("dolphin_efb_scale" to listOf("1", "2", "3", "4")),
        N3ds to ("citra_resolution_factor" to listOf("1", "2", "3")), Ps2 to ("armsx2_upscale" to listOf("1x", "2x", "3x", "4x")),
        Vita to ("vita3k_resolution" to listOf("1x (960x544)", "1.5x", "2x")),
        // Eden's and Eglantine's: a share of the console's own picture, 1080p docked and 720p in the hand.
        Switch to ("eden_resolution" to SWITCH), Switch2 to ("eglantine_resolution" to SWITCH))
    private val SWITCH get() = listOf("0.5x", "0.75x", "1x", "1.5x", "2x")

    fun choices(system: GameSystem): List<String> = known[system]?.second.orEmpty()
    /** GameCube, Wii, PlayStation 2 and 3DS count in multiples of the console's own: for the 3DS, of its top screen. */
    fun label(system: GameSystem, choice: String) = if (system == Switch || system == Switch2) choice.removeSuffix("x").toFloatOrNull()
        ?.let { "$choice (${(1080 * it).toInt()}p docked, ${(720 * it).toInt()}p handheld)" } ?: choice else if (system == Vita) mapOf("1.5x" to "1440x816", "2x" to "1920x1088")[choice] ?: "960x544" else choice.removeSuffix("x").toIntOrNull()?.let { if (system == Ps2) "${640 * it}x${448 * it}" else if (system == N3ds) "${400 * it}x${240 * it}" else "${640 * it}x${528 * it}" } ?: choice
    /** The console's own picture among the choices: the first, but for the Switch's, which can also go below it. */
    fun own(system: GameSystem): String? = if (system == Switch || system == Switch2) "1x" else choices(system).firstOrNull()
    /** What a game starts with when nothing else is chosen. */
    fun usual(system: GameSystem): String? = known[system]?.let { system.options()[it.first] }
    fun options(system: GameSystem, own: String?): Map<String, String> =
        known[system]?.takeIf { own in it.second }?.let { mapOf(it.first to own!!) }.orEmpty()

    /** A game's resolution: its own choice when it has one, else the performance profile's, else the console's usual. */
    fun options(system: GameSystem, own: String?, profile: PerformanceProfile): Map<String, String> =
        options(system, own).ifEmpty { options(system, profile.resolution(choices(system).dropWhile { it != own(system) }, usual(system))) }
}

/**
 * How a game trades sharpness for speed, on the consoles with a choice of resolution, as on the iPhone. Balanced sets
 * nothing: each console keeps its usual resolution. Performance is the console's own (the lowest); Quality is one step
 * above the usual. Only the resolution changes, and a resolution chosen for one game always wins.
 */
enum class PerformanceProfile(val label: String, val detail: String) {
    Quality("Quality", "Sharper picture, one step up in resolution. Needs a strong device and runs warmer."),
    Balanced("Balanced", "Kestrel Lab's usual settings for each console."),
    Performance("Performance", "The console's own resolution. Smoothest and coolest-running.");

    /** The resolution this profile picks from a console's choices (lowest first), or null to leave it as it is. */
    fun resolution(choices: List<String>, usual: String?): String? = when (this) {
        Balanced -> null
        Performance -> choices.firstOrNull()
        Quality -> if (usual == null) choices.getOrNull(1) else choices.indexOf(usual).takeIf { it >= 0 }?.let { choices.getOrNull(it + 1) }
    }

    companion object {
        fun supports(system: GameSystem) = Resolution.choices(system).isNotEmpty()
    }
}

/** The Lynx picture's turn, as Handy's handy_rot names it. Automatic follows the cartridge; the others are for games whose header doesn't say. */
enum class LynxRotation(val label: String, val option: String) {
    Automatic("Automatic", "Auto"), Off("Off", "None"), Clockwise("Clockwise", "270"), UpsideDown("Upside down", "180"), Anticlockwise("Anticlockwise", "90");

    /** The pause menu steps through them in this order, as on the iPhone. */
    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Where a PS Vita game takes the player's touches: its front screen, or the panel on its back that some games use. */
enum class VitaTouch(val label: String, val detail: String, val option: String) {
    Front("Front screen", "Touches on the picture are the Vita's screen.", "Front screen"),
    Rear("Rear pad", "Touches on the picture are the panel on the Vita's back.", "Back panel");

    fun next() = entries[(ordinal + 1) % entries.size]
}

/** Switch and Switch 2: the console in its dock or in the hand, as eden_mode and eglantine_mode name it. Used when the game starts. */
enum class SwitchMode(val label: String, val detail: String, val option: String) {
    Docked("Docked", "As on a TV: a 1080p picture and a Pro Controller.", "Docked"),
    Handheld("Handheld", "As in the hand: a 720p picture, the console's own controls and its touch screen. Lighter for the device.", "Handheld");
}

/** PS2 on ARMSX2: how the main CPU's floating point is worked out (armsx2_ee_fpu), as the iPhone offers it. Used when the game starts. */
enum class Ps2EeFloat(val label: String, val detail: String) {
    Native("Native", "Fast, with the PS2's own limits on numbers. Right for nearly every game."),
    Exact("Exact", "The PS2's arithmetic to the last bit. Slower; for a game whose physics, camera or menus go wrong.");
}

/** PS2 on ARMSX2: how the graphics thread waits for the vector unit's work (armsx2_gs_queue_mode). Used when the game starts. */
enum class Ps2GsQueue(val label: String, val detail: String) {
    Ordinary("Ordinary", "The emulator's own way."),
    Park("Park", "Sleeps until the next piece is ready: less heat and battery. May cost a little speed."),
    Spin("Spin", "Keeps checking: can be smoother on fast phones, at more heat and battery.");
}

/** One game's own choices. Null follows Settings. */
data class GameChoices(
    val shape: PictureShape = PictureShape.Original,
    val touchPicture: TouchPicture? = null,
    val smooth: Boolean? = null,
    val effect: ScreenEffect? = null,
    val latency: SoundLatency? = null,
    val runAhead: RunAhead? = null,
    val language: GameLanguage? = null,
    /** Touch buttons a tap keeps pressed until the next tap. */
    val hold: Int = 0,
    val rumble: Boolean = true,
    /** The button mapping used for this game instead of its console's. */
    val mapping: String? = null,
    val resolution: String? = null,
    /** Null is the one the game is known for. */
    val wii: WiiController? = null,
    /** PlayStation 2: the community's patches for this game, where there are any. */
    val widescreen: Boolean = false,
    val sharper: Boolean = false,
    /** Wii: where the game's pointer sits, as the player lined it up: centre across, centre down, half its reach each way. */
    val pointer: List<Float>? = null,
    /** GameCube, Wii, PSP, 3DS and N64: the game's HD texture pack, from Texture Packs. */
    val hdTextures: Boolean = false,
    /** Wii U: the GamePad's screen shown in place of the TV's. */
    val padScreen: Boolean = false,
    /** The screen effect stays on when the game slows down, without asking again (the slowdown notice's Keep). */
    val keepEffect: Boolean = false,
    /** Lynx: the picture's turn. */
    val lynxRotation: LynxRotation = LynxRotation.Automatic,
    /** PS Vita: the screen or the rear pad. */
    val vitaTouch: VitaTouch = VitaTouch.Front,
    /** DS and 3DS: how the two screens are arranged, and whether the touch screen takes the top screen's place. */
    val screens: ScreenLayout = ScreenLayout.Automatic,
    val swapScreens: Boolean = false,
    /** Adjust picture: where the player put the picture, held upright and held sideways. */
    val pictureUpright: PicturePlacement? = null,
    val pictureSideways: PicturePlacement? = null,
    /** Quality, Balanced or Performance for this game; null follows Settings. */
    val performance: PerformanceProfile? = null,
    /** The emulator for this game, on consoles with more than one (CoreChoice); null follows Settings > Emulator cores. */
    val core: String? = null,
    /** Switch and Switch 2: docked or handheld. */
    val switchMode: SwitchMode = SwitchMode.Docked,
    /** Battery saver for this game (BatterySaver); null follows Settings. */
    val batterySaver: BatterySaving? = null,
    /** PS2: the EE's floating point and the GS's packet queue; null is the emulator's own. */
    val ps2EeFloat: Ps2EeFloat? = null,
    val ps2GsQueue: Ps2GsQueue? = null,
    /** Wii: a MotionPlus in the Remotes, for the games that need one. Used the next time the game starts, or at once while it plays. */
    val wiiMotionPlus: Boolean = false,
    /** Wii: Player 1's Remote tilts and turns with this device (WiiMotion), and points where its top edge points (`wiiAim`). */
    val wiiMotion: Boolean = false,
    val wiiAim: Boolean = true,
    /** Wii with the Nunchuk: the right stick swings the Remote, and the left one, with L3 held, the Nunchuk. */
    val wiiGestures: Boolean = false,
) {
    /** The Wii U's screen, the Lynx's turn and the Vita's touch: options the emulators read again whenever they change. */
    fun view(system: GameSystem): Map<String, String> = when (system) {
        WiiU -> mapOf("cemu_view" to if (padScreen) "GamePad screen" else "TV screen")
        Lynx -> mapOf("handy_rot" to lynxRotation.option)
        Vita -> mapOf("vita3k_touch" to vitaTouch.option)
        Switch -> mapOf("eden_mode" to switchMode.option)
        Switch2 -> mapOf("eglantine_mode" to switchMode.option)
        else -> emptyMap()
    }
    fun patches(system: GameSystem): Map<String, String> = when (system) {
        Ps2 -> mapOf("armsx2_widescreen_patches" to if (widescreen) "enabled" else "disabled", "armsx2_no_interlacing_patches" to if (sharper) "enabled" else "disabled",
            // Always said, so one game's choice never carries over (cores/patches/armsx2-0005 reads them as the game starts).
            "armsx2_ee_fpu" to (ps2EeFloat ?: Ps2EeFloat.Native).name, "armsx2_gs_queue_mode" to (ps2GsQueue ?: Ps2GsQueue.Ordinary).name)
        // Dolphin's widescreen hack: more of the scene at the sides. Only set when chosen, so the emulator's own default
        // (off) is untouched otherwise; it changes only what is drawn, not the console's memory.
        GameCube, Wii -> if (widescreen) mapOf("dolphin_widescreen_hack" to "enabled") else emptyMap()
        else -> emptyMap()
    }
    fun performance() = performance ?: Prefs.performance
    fun batterySaving() = batterySaver ?: Prefs.batterySaver
    fun effect(system: GameSystem) = (effect?.takeIf { it.suits(system) } ?: ScreenEffect.default(system)).takeIf { ScreenEffect.supports(system) } ?: ScreenEffect.None
    fun ahead(system: GameSystem) = if (system in RunAhead.systems) runAhead ?: Prefs.runAhead else RunAhead.Off
    fun smooth() = smooth ?: Prefs.smoothPicture
    fun latency() = latency ?: Prefs.latency
    fun touchPicture(system: GameSystem) = if (TouchPicture.supports(system)) touchPicture ?: Prefs.touchPicture else TouchPicture.Fit

    fun write() = JSONObject().apply {
        if (shape != PictureShape.Original) put("shape", shape.name)
        touchPicture?.let { put("touchPicture", it.name) }
        smooth?.let { put("smooth", it) }
        effect?.let { put("effect", it.name) }
        latency?.let { put("latency", it.name) }
        runAhead?.let { put("runAhead", it.name) }
        language?.let { put("language", it.name) }
        if (hold != 0) put("hold", hold)
        if (!rumble) put("rumble", false)
        mapping?.let { put("mapping", it) }
        resolution?.let { put("resolution", it) }
        wii?.let { put("wii", it.name) }
        if (widescreen) put("widescreen", true)
        if (sharper) put("sharper", true)
        pointer?.let { put("pointer", it.joinToString(",")) }
        if (hdTextures) put("hdTextures", true)
        if (padScreen) put("padScreen", true)
        if (lynxRotation != LynxRotation.Automatic) put("lynxRotation", lynxRotation.name)
        if (vitaTouch != VitaTouch.Front) put("vitaTouch", vitaTouch.name)
        if (keepEffect) put("keepEffect", true)
        if (screens != ScreenLayout.Automatic) put("screens", screens.name)
        if (swapScreens) put("swapScreens", true)
        pictureUpright?.let { put("pictureUpright", it.write()) }
        pictureSideways?.let { put("pictureSideways", it.write()) }
        performance?.let { put("performance", it.name) }
        core?.let { put("core", it) }
        if (switchMode != SwitchMode.Docked) put("switchMode", switchMode.name)
        batterySaver?.let { put("batterySaver", it.name) }
        ps2EeFloat?.let { put("ps2EeFloat", it.name) }
        ps2GsQueue?.let { put("ps2GsQueue", it.name) }
        if (wiiMotionPlus) put("wiiMotionPlus", true)
        if (wiiMotion) put("wiiMotion", true)
        if (!wiiAim) put("wiiAim", false)
        if (wiiGestures) put("wiiGestures", true)
    }

    companion object {
        private inline fun <reified E : Enum<E>> JSONObject.pick(key: String): E? = optString(key).let { name -> enumValues<E>().firstOrNull { it.name == name } }

        fun read(from: JSONObject) = readFirst(from).copy(lynxRotation = from.pick<LynxRotation>("lynxRotation") ?: LynxRotation.Automatic,
            vitaTouch = from.pick<VitaTouch>("vitaTouch") ?: VitaTouch.Front, screens = from.pick<ScreenLayout>("screens") ?: ScreenLayout.Automatic,
            swapScreens = from.optBoolean("swapScreens"), pictureUpright = PicturePlacement.read(from.optString("pictureUpright").ifEmpty { null }),
            pictureSideways = PicturePlacement.read(from.optString("pictureSideways").ifEmpty { null }), performance = from.pick<PerformanceProfile>("performance"),
            core = from.optString("core").ifEmpty { null }, switchMode = from.pick<SwitchMode>("switchMode") ?: SwitchMode.Docked,
            batterySaver = from.pick<BatterySaving>("batterySaver"),
            ps2EeFloat = from.pick<Ps2EeFloat>("ps2EeFloat"), ps2GsQueue = from.pick<Ps2GsQueue>("ps2GsQueue"),
            wiiMotionPlus = from.optBoolean("wiiMotionPlus"), wiiMotion = from.optBoolean("wiiMotion"), wiiAim = from.optBoolean("wiiAim", true),
            wiiGestures = from.optBoolean("wiiGestures"))

        private fun readFirst(from: JSONObject) = GameChoices(from.pick<PictureShape>("shape") ?: PictureShape.Original, from.pick<TouchPicture>("touchPicture"),
            if (from.has("smooth")) from.optBoolean("smooth") else null, from.pick<ScreenEffect>("effect"), from.pick<SoundLatency>("latency"), from.pick<RunAhead>("runAhead"),
            from.pick<GameLanguage>("language"), from.optInt("hold"), from.optBoolean("rumble", true), from.optString("mapping").ifEmpty { null },
            from.optString("resolution").ifEmpty { null }, from.pick<WiiController>("wii"), from.optBoolean("widescreen"), from.optBoolean("sharper"),
            from.optString("pointer").split(',').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 4 }, from.optBoolean("hdTextures"), from.optBoolean("padScreen"),
            keepEffect = from.optBoolean("keepEffect"))
    }
}

/** Every game's own choices, kept by its place in this library. Compose state, like Prefs. */
object GameSettings {
    private val store by lazy { KestrelApp.context.getSharedPreferences("games", Context.MODE_PRIVATE) }
    private val known = mutableStateMapOf<String, GameChoices>()

    init {
        for ((id, value) in store.all) runCatching { known[id] = GameChoices.read(JSONObject(value as String)) }
    }

    operator fun get(game: Game): GameChoices = known[game.id] ?: GameChoices()

    fun change(game: Game, how: GameChoices.() -> GameChoices) {
        val next = this[game].how()
        if (next == GameChoices()) known.remove(game.id) else known[game.id] = next
        store.edit { if (next == GameChoices()) remove(game.id) else putString(game.id, next.write().toString()) }
        Session.applySettings()
    }
}
