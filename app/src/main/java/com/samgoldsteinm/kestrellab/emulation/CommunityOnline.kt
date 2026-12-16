package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Online play through community servers (CommunityRules.kt): the player's choices, kept in their own settings file and
 * read as Compose state, the Nintendo Wi-Fi server list, and what a game starts with. Main thread, except where it says.
 */
object CommunityOnline {
    private val prefs by lazy { KestrelApp.context.getSharedPreferences("online", Context.MODE_PRIVATE) }
    /** Goes up with every change, so the screens that read a choice read it again. */
    private var changes by mutableIntStateOf(0)

    val store = object : OnlineStore {
        override fun get(key: String): String? { changes; return prefs.getString(key, null) }
        override fun set(key: String, value: String?) {
            prefs.edit(commit = true) { if (value == null) remove(key) else putString(key, value) }
            changes++
        }
    }

    fun text(console: OnlineConsole, name: String) = store.get(CommunityRules.key(console, name)).orEmpty()
    fun setText(console: OnlineConsole, name: String, value: String) = store.set(CommunityRules.key(console, name), value)

    var noticeAccepted: Boolean
        get() = CommunityRules.noticeAccepted(store)
        set(value) = store.set(CommunityRules.NOTICE_KEY, value.toString())

    fun forAll(console: OnlineConsole) = CommunityRules.enabledForAll(store, console)
    fun setForAll(console: OnlineConsole, on: Boolean) = store.set(CommunityRules.key(console, "all"), on.toString())
    fun gameChoice(game: Game) = CommunityRules.gameChoice(store, game.id)
    fun setGameChoice(game: Game, on: Boolean?) = store.set(CommunityRules.gameKey(game.id), on?.toString())
    fun isOn(game: Game) = CommunityRules.isOn(store, game.system, game.id) && available(OnlineConsole.of(game.system))

    /** melonDS DS, the DS core with Wi-Fi, is in this build. The cores stay inside the APK, not unpacked beside it, so it is
     *  looked for there (and in the unpacked folder, where a device unpacks them anyway). */
    val dsCoreHere: Boolean by lazy {
        val name = "lib${CommunityRules.DS_CORE}_libretro.so"
        val info = KestrelApp.context.applicationInfo
        File(info.nativeLibraryDir, name).isFile || (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).any { apk ->
            runCatching { java.util.zip.ZipFile(apk).use { zip -> zip.entries().asSequence().any { it.name.startsWith("lib/") && it.name.endsWith("/$name") } } }.getOrDefault(false)
        }
    }

    /** Whether this build can play the console online at all. */
    fun available(console: OnlineConsole?) = console != null && (console != OnlineConsole.Ds || dsCoreHere)

    // ---- Nintendo Wi-Fi servers ------------------------------------------------------------------------------------

    /** Kestrel Lab's own copy of the list (the iPhone app's, which every app shares), the only place a refresh downloads from. */
    const val REFRESH_URL = "https://raw.githubusercontent.com/kestrellab/kestrel-iphone/main/Texel/Resources/Online/wfc-servers.json"

    private val folder get() = File(KestrelApp.context.filesDir, "Online")
    private val downloaded get() = File(folder, "wfc-servers.json")

    private val bundled: WfcList? by lazy {
        runCatching { KestrelApp.context.assets.open("online/wfc-servers.json").use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull()?.let(CommunityRules::parseWfc)
    }

    /** The servers to offer: a downloaded list when it is at least as new as the app's own, else the app's own. */
    var servers by mutableStateOf(load())
        private set

    private fun load(): List<WfcServer> =
        CommunityRules.pick(bundled, runCatching { downloaded.readText() }.getOrNull()?.let(CommunityRules::parseWfc))

    fun chosen(): WfcServer? = CommunityRules.chosenWfc(store, servers)
    fun choose(server: WfcServer) = store.set(CommunityRules.WFC_SERVER_KEY, server.id)

    /** Downloads Kestrel Lab's copy of the list and keeps it when it is usable. What to tell the player. */
    suspend fun refresh(): String {
        val count = withContext(Dispatchers.IO) {
            runCatching {
                val link = URL(REFRESH_URL).openConnection() as HttpURLConnection
                link.connectTimeout = 20_000
                link.readTimeout = 20_000
                link.useCaches = false
                link.setRequestProperty("User-Agent", "KestrelLab")
                try {
                    if (link.responseCode != 200) return@runCatching -1
                    val text = link.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
                    val list = CommunityRules.parseWfc(text) ?: return@runCatching -1
                    val usable = CommunityRules.usable(list)
                    if (usable.isEmpty()) return@runCatching -1
                    folder.mkdirs()
                    File(folder, "wfc-servers.json.new").apply { writeText(text) }.renameTo(downloaded)
                    usable.size
                } finally {
                    link.disconnect()
                }
            }.getOrElse { -2 }
        }
        servers = load()
        return when {
            count >= 0 -> "Server list updated: $count servers."
            count == -1 -> "The downloaded list had no usable servers. The current list is kept."
            else -> "Couldn't download the server list. The current list is kept."
        }
    }

    // ---- The consoles' logins --------------------------------------------------------------------------------------

    /** The DS's Nintendo Wi-Fi login, which melonDS DS keeps in its folder among the system files. */
    private val dsLogin get() = File(SystemFiles.folder, "melonDS DS/wfcsettings.bin")

    /** Each Wii game's own NAND keeps its login (the user id behind every friend code). */
    private fun wiiLogins(): List<File> = File(KestrelApp.context.filesDir, "Saves").listFiles()?.map { File(it, "User/Wii/shared2/DWC_AUTHDATA") }?.filter { it.isFile }.orEmpty()

    /**
     * Clears the DS's and the Wii's saved Nintendo Wi-Fi login. The next connection makes a new one, and games' friend
     * codes change. Game saves are left alone. How many files were removed. Off the main thread.
     */
    fun resetLogins(): Int = (listOf(dsLogin).filter { it.isFile } + wiiLogins()).count { it.delete() }

    // ---- Starting a game -------------------------------------------------------------------------------------------

    /** Where WiiLink's patch codes go for Dolphin (<folder>/<ID4>D<revision>.txt), or null when there are none. Off the main thread. */
    private fun wiiLinkPatches(): String? {
        val target = File(folder, "WiiLink")
        val marker = File(target, ".source.json")
        val data = runCatching { KestrelApp.context.assets.open("online/wiilink-wfc-patches.json").use { it.readBytes() } }.getOrNull() ?: return null
        if (marker.isFile && marker.readBytes().contentEquals(data)) return target.path
        val patches = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(String(data, Charsets.UTF_8)).let { root ->
                (root as kotlinx.serialization.json.JsonObject)["patches"]!!.let { it as kotlinx.serialization.json.JsonObject }
                    .mapValues { (_, value) -> (value as kotlinx.serialization.json.JsonPrimitive).content }
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        target.deleteRecursively()
        return runCatching {
            target.mkdirs()
            for ((title, codes) in patches) if (Regex("^[A-Z0-9]{4}D[0-9]{2}$").matches(title)) File(target, "$title.txt").writeText(codes + "\n")
            marker.writeBytes(data)
            target.path
        }.getOrNull()
    }

    /** What a game starts with. `room`: it is played in a room by code, which keeps all of this off. Off the main thread. */
    fun launch(game: Game, room: Boolean): CommunityRules.Launch {
        val own = GameSettings[game]
        val patches = if (!room && game.system == com.samgoldsteinm.kestrellab.library.GameSystem.Wii && CommunityRules.isOn(store, game.system, game.id) &&
            CommunityRules.chosenWfc(store, servers)?.patchesWiiGames == true) wiiLinkPatches() else null
        return CommunityRules.launch(game.system, game.id, store, servers, room, dsCoreHere, patches, own.screens, own.swapScreens)
    }

    /** Sets or clears every variable the cores read for these modes, before the core starts. */
    fun apply(launch: CommunityRules.Launch) {
        for ((name, value) in launch.environment) Native.env(name, value)
        // Without the codes the game would still reach WiiLink's server, but unpatched: the folder stays unset then.
        if (launch.environment["KESTREL_WFC_DNS"] != null) AppLog.write("online", "Nintendo Wi-Fi through ${launch.environment["KESTREL_WFC_DNS"]}" +
            if (launch.environment["KESTREL_WFC_GECKO_DIR"] != null) ", with WiiLink's codes" else "")
    }
}
