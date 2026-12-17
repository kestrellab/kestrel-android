package com.samgoldsteinm.kestrellab

import com.samgoldsteinm.kestrellab.emulation.PhonePads
import com.samgoldsteinm.kestrellab.library.CoverStyle
import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.emulation.GameLanguage
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.Mappings
import com.samgoldsteinm.kestrellab.emulation.RunAhead
import com.samgoldsteinm.kestrellab.emulation.ScreenEffect
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.SoundLatency
import com.samgoldsteinm.kestrellab.emulation.TouchPicture
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.LibrarySort
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.library.SystemFiles
import com.samgoldsteinm.kestrellab.music.Music
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.ui.SettingsPart
import com.samgoldsteinm.kestrellab.ui.DeckStyle
import com.samgoldsteinm.kestrellab.ui.Palette
import com.samgoldsteinm.kestrellab.ui.TileStyle
import kotlin.reflect.KProperty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class KestrelApp : Application() {
    override fun onCreate() {
        super.onCreate()
        context = this
        // The log the player can share from Help (emulation/AppLog.kt); old iPhone games' process keeps its own file.
        val process = Application.getProcessName() ?: packageName
        com.samgoldsteinm.kestrellab.emulation.AppLog.start(this, process)
        com.samgoldsteinm.kestrellab.emulation.Reports.begin(main = process == packageName)
        // Made here, before any screen: Compose state first made inside a screen can't be read elsewhere until it's done.
        // Kestrel Lab's folder the player can see, and bringing into it what an older version kept elsewhere.
        if (process == packageName) com.samgoldsteinm.kestrellab.library.Storage.begin()
        listOf(App, Prefs, GameSettings, Mappings, Library, Art, Session, SystemFiles, Share, Manuals, Manuals.Batch, Art.All, Music, PhonePads, com.samgoldsteinm.kestrellab.emulation.Achievements, com.samgoldsteinm.kestrellab.sync.Updates).hashCode()
    }

    companion object {
        lateinit var context: Context
            private set
        /** Work that outlives a screen: scans, cover lookups, writing the library. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}

/** What is on screen. Home is always at the bottom; pages open over it and the back gesture closes them. */
object App {
    val pages = mutableStateListOf<Page>()
    var playing by mutableStateOf<Game?>(null)
    var quickMenu by mutableStateOf(false)
    /** True while the last thing touched was a controller: button hints and the controller's layout follow it. */
    var controller by mutableStateOf(false)
    /** The game whose manual is open, over whatever else is on screen. */
    var reading by mutableStateOf<Game?>(null)
    /** An Xbox game the emulator can't start until the app starts again: it keeps the last one until then. */
    var restartFor by mutableStateOf<Game?>(null)
    /** A sentence for the player, shown briefly at the bottom. */
    var notice by mutableStateOf<String?>(null)

    val grid: Boolean get() = if (controller) Prefs.controllerGrid else Prefs.touchGrid
    fun useGrid(on: Boolean) { if (controller) Prefs.controllerGrid = on else Prefs.touchGrid = on }

    fun open(page: Page) { if (pages.lastOrNull() != page) pages.add(page) }
    fun back() { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }
}

sealed interface Page {
    data class GameDetails(val id: String) : Page
    data object Settings : Page
    data object HomeDesign : Page
    data class GameSettings(val id: String) : Page
    /** The consoles, one console's mappings, or one mapping. */
    data class Mapping(val system: String? = null, val mapping: String? = null) : Page
    data object Icons : Page
    /** Covers to choose from for a game. */
    data class Covers(val id: String) : Page
    /** One game's manual: which it is, and where to get one. */
    data class Manual(val id: String) : Page
    /** A game's cheats. */
    data class Cheats(val id: String) : Page
    /** A 3DS or Wii U game's update and DLC. */
    data class AddOns(val id: String) : Page
    /** A Vita game's license: the player's own .rif, work.bin or zRIF code. */
    data class VitaLicense(val id: String) : Page
    /** Settings › System files › Wii: the player's own Wii's system backup. */
    data object WiiBackup : Page
    data object Manuals : Page
    data object MenuMusic : Page
    data object SaveBackup : Page
    data object SaveImport : Page
    /** Settings › Add files: anything, each sent where it belongs. */
    data object AddFiles : Page
    /** What Kestrel Lab keeps, and where the games it downloads go. */
    data object Storage : Page
    /** Settings › Controls › Controller skins: imported .deltaskin files, opened at one console. */
    data class Skins(val system: String? = null) : Page
    /** Playing with friends; from a game's page, with that game. */
    data class Online(val id: String? = null) : Page
    /** Settings › Playing › Online: Dreamcast, PSP, GameCube, DS and Wii through community servers. */
    data object OnlineSettings : Page
    /** How to play online, opened at one guide (ui/OnlineGuide.kt). */
    data class OnlineGuide(val id: String) : Page
    data object Licences : Page
    data object Help : Page
    /** The welcome tour: by itself on a first start, and from Help. */
    data object Welcome : Page
    /** Help › Adding games: how, which files, system files and texture packs. */
    data object AddingGames : Page
    data object SystemFiles : Page
    data object Wifi : Page
    data object Drive : Page
    /** Settings › Library › Games from Google Drive: any folder there, looked through for games to add. */
    data object DriveGames : Page
    /** What to bring from the iPhone, or to send to it: the list of consoles, or one of them. */
    data class WifiGet(val system: String? = null, /** From Google Drive, not over Wi-Fi. */ val drive: Boolean = false,
                       /** From Cloud Sync's folder. */ val cloud: Boolean = false) : Page
    /** Settings › Data › Cloud Sync. */
    data object Cloud : Page
    data class WifiSend(val system: String? = null, val cloud: Boolean = false) : Page
    /** docs/whats-new.md, after an update and from Settings › About. */
    data object WhatsNew : Page
    /** Kestrel Labs: experiments, off until the player turns them on. */
    data object Labs : Page
    /** Settings › Emulator cores: a default for each console with more than one. */
    data object EmulatorCores : Page
    /** A problem report to fill in, sent through Android's share sheet; what is known already filled in. */
    data class Report(val console: String? = null, val game: String = "", val error: String = "") : Page
    /** Settings › Crash reports, and one of them. */
    data object CrashReports : Page
    data class CrashReport(val id: String) : Page
    /** A game's in-game saves and memory cards, out to other emulators. */
    data class SaveExport(val id: String) : Page
    /** A game's achievements and leaderboards, from its page, as last played. */
    data class Achievements(val id: String) : Page
}

/** The player's settings. Each is Compose state, so a change shows at once everywhere. */
object Prefs {
    private val store by lazy { KestrelApp.context.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    class Setting<T>(read: () -> T, private val write: (T) -> Unit) {
        private val state = mutableStateOf(read())
        operator fun getValue(owner: Any?, property: KProperty<*>): T = state.value
        operator fun setValue(owner: Any?, property: KProperty<*>, value: T) {
            state.value = value
            write(value)
        }
    }

    private fun flag(key: String, default: Boolean) =
        Setting({ store.getBoolean(key, default) }, { store.edit { putBoolean(key, it) } })

    private fun text(key: String) = Setting({ store.getString(key, null).orEmpty() }, { store.edit { putString(key, it) } })

    private fun word(key: String, default: String) = Setting({ store.getString(key, null) ?: default }, { store.edit { putString(key, it) } })

    private fun number(key: String, default: Float) =
        Setting({ store.getFloat(key, default) }, { store.edit { putFloat(key, it) } })

    private fun whole(key: String, default: Int) = Setting({ store.getInt(key, default) }, { store.edit { putInt(key, it) } })

    private inline fun <reified E : Enum<E>> choice(key: String, default: E) = Setting(
        { store.getString(key, null).let { saved -> enumValues<E>().firstOrNull { it.name == saved } } ?: default },
        { value -> store.edit { putString(key, value.name) } })

    private inline fun <reified E : Enum<E>> maybe(key: String) = Setting<E?>(
        { store.getString(key, null).let { saved -> enumValues<E>().firstOrNull { it.name == saved } } },
        { value -> store.edit { putString(key, value?.name) } })

    var palette by choice("appearance.palette", Palette.Neon)
    var tiles by choice("home.tileStyle", TileStyle.Plain)
    var deck by choice("home.landscapeStyle", DeckStyle.Spotlight)
    var sort by choice("library.sort", LibrarySort.Title)
    var hideNames by flag("library.hideNames", false)
    var touchGrid by flag("layout.touch", false)
    var controllerGrid by flag("layout.controller", true)
    var onlineCovers by flag("covers.online", true)
    var coverStyle by choice("detail.coverStyle", CoverStyle.Automatic)
    var autoManuals by flag("manuals.automatic", false)
    /** Sync: other devices' HD texture packs (large) and manuals come here, and this device's are listed for them. */
    var syncTextures by flag("sync.textures", false)
    var syncManuals by flag("sync.manuals", true)
    var music by flag("music.on", false)
    var musicLevel by number("music.level", 0.5f)
    /** A MenuTrack's name, or a Song's choice. */
    var musicTrack by word("music.track", "Glass")
    /** The menus' clicks as a controller moves through them (music/MenuSounds.kt): 0 is off. Quiet to begin with, as on the iPhone. */
    var soundLevel by number("sounds.level", 0.4f)
    /** Remove animations: what moves in the menus changes at once instead (ui/Motion.kt). Android's own setting does the same. */
    var removeAnimations by flag("motion.remove", false)
    var backupStates by flag("saveBackup.includeStates", false)
    var manualsOnMobile by flag("manuals.mobile", false)

    var smoothPicture by flag("picture.smooth", false)
    var ambientGlow by flag("picture.ambientGlow", true)
    var handheldEffect by choice("screenEffect.handheld", ScreenEffect.None)
    var televisionEffect by choice("screenEffect.tv", ScreenEffect.None)
    var touchPicture by choice("touchPicture.default", TouchPicture.Fit)
    var showClock by flag("play.clock", false)
    var showRate by flag("play.frameRate", false)
    /** Ask GitHub for a newer build each time the app opens (Settings, About). Off until the player turns it on. */
    var checkUpdates by flag("about.checkUpdates", false)
    var latency by choice("sound.latency", SoundLatency.Automatic)
    var runAhead by choice("runAhead.frames", RunAhead.Off)
    /** Null follows the device's own language. */
    var language by maybe<GameLanguage>("gameLanguage")
    var phonePads by flag("phoneControllers.on", false)
    var rumble by flag("controllerRumble", true)
    var rumbleStrength by number("controllerRumble.strength", 1f)
    var padOpacity by number("touch.opacity", 0.75f)
    var padSize by number("touch.size", 1f)
    var padTint by choice("touch.tint", com.samgoldsteinm.kestrellab.ui.PadTint.Clear)
    /** How every console's touch buttons look, unless a game's settings chose for its console: a look's id (ui/SkinLooks.kt). */
    var padLook by word("touch.look", com.samgoldsteinm.kestrellab.ui.LOOK_CONSOLE)
    private val consoleLooks = androidx.compose.runtime.mutableIntStateOf(0)

    /** The look chosen for one console in a game's settings, or null to follow Settings. */
    fun consoleLook(system: com.samgoldsteinm.kestrellab.library.GameSystem): String? {
        consoleLooks.intValue
        return store.getString("touch.look.${system.name}", null)
    }

    fun setConsoleLook(system: com.samgoldsteinm.kestrellab.library.GameSystem, id: String?) {
        store.edit { if (id == null) remove("touch.look.${system.name}") else putString("touch.look.${system.name}", id) }
        consoleLooks.intValue++
    }
    private val consoleChoices = androidx.compose.runtime.mutableIntStateOf(0)

    /** One console's own touch-control choice (`name`: display, overlayLook, tint, opacity, overlay), or null if none was made. */
    fun consoleChoice(name: String, system: com.samgoldsteinm.kestrellab.library.GameSystem): String? {
        consoleChoices.intValue
        return store.getString("touch.$name.${system.name}", null)
    }

    fun setConsoleChoice(name: String, system: com.samgoldsteinm.kestrellab.library.GameSystem, value: String?) {
        store.edit { if (value == null) remove("touch.$name.${system.name}") else putString("touch.$name.${system.name}", value) }
        consoleChoices.intValue++
    }

    /** One game's own full-screen overlay layout ("Save for this game"), or null to use its console's. */
    fun gameOverlay(game: String): String? {
        consoleChoices.intValue
        return store.getString("touch.overlay.game.$game", null)
    }

    fun setGameOverlay(game: String, value: String?) {
        store.edit { if (value == null) remove("touch.overlay.game.$game") else putString("touch.overlay.game.$game", value) }
        consoleChoices.intValue++
    }

    /** The touch-control editor's guided tour was seen (it shows by itself the first time only). */
    var editorTourSeen by flag("touch.editorTourSeen", false)
    var vibration by flag("touch.vibration", true)
    /** The shortcuts strip under the picture while the touch buttons show, and its four shortcuts (emulation/Shortcuts.kt). */
    var shortcutsShown by flag("quickActions.shown", true)
    var shortcutSlots by text("quickActions.slots")
    var playerName by text("online.name")
    var resumeGames by flag("play.resume", true)
    var rewind by flag("play.rewind", true)
    /** Seconds of play between the saves made for the rewind timeline (SaveStates.INTERVALS); 0 is off. As on the iPhone. */
    var autoSave by whole("rewindInterval", 30)
    /** Quality, Balanced or Performance for every game whose console has a choice of resolution; a game can have its own. */
    var performance by choice("performanceProfile", com.samgoldsteinm.kestrellab.emulation.PerformanceProfile.Balanced)
    var volume by number("sound.volume", 1f)
    /** Battery saver for the heavy consoles (emulation/BatterySaver.kt); a game can have its own. */
    var batterySaver by choice("batterySaver", com.samgoldsteinm.kestrellab.emulation.BatterySaving.Auto)
    /** Keep a 30-second replay (emulation/Replay.kt). Off until the player turns it on: encoding takes battery. */
    var keepReplay by flag("replay.keep", false)
    var settingsPart by choice("settings.part", SettingsPart.Display)
}
