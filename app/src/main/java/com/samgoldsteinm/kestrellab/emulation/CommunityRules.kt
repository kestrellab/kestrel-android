package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// Online play through the emulators' own network code and community servers run by volunteers, as on the iPhone
// (OnlinePlay.swift, NintendoWFC.swift) and Windows: Dreamcast through Flycast's DCNet, PSP ad hoc through a PRO ad hoc
// server, GameCube through the broadband adapter, DS and Wii through the community servers that replaced Nintendo Wi-Fi
// Connection. Everything is off until the player turns it on. Nothing here ever points a game at Nintendo or Sony.
// This file is the part without Android, so the tests can run it; CommunityOnline.kt keeps the choices and starts games.
// Not the same as room-code play (OnlinePlay.kt, netplay/), which a game in a room keeps exactly as it is.

/** Where the choices are kept: the app's own settings, or a map in the tests. */
interface OnlineStore {
    fun get(key: String): String?
    fun set(key: String, value: String?)
}

class MapStore(val map: MutableMap<String, String> = mutableMapOf()) : OnlineStore {
    override fun get(key: String) = map[key]
    override fun set(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

/** The consoles that play online through community servers, with the iPhone's keys and words. */
enum class OnlineConsole(val key: String, val system: GameSystem, val title: String, val featureName: String, val help: String) {
    Dreamcast("dreamcast", GameSystem.Dreamcast, "Dreamcast", "Online (DCNet)",
        "When a game dials out, Flycast's DCNet service connects it to the community servers. Known to work: Phantasy Star Online (ver. 1 and 2), " +
            "Quake III Arena, ChuChu Rocket!, Alien Front Online, Daytona USA and about 60 more listed at flyca.st. In the game's own network settings, " +
            "any dial-up login works (DCNet suggests flycast1 / password). Some games ask for their own sign-up on the server."),
    Psp("psp", GameSystem.Psp, "PlayStation Portable", "Online ad hoc and infrastructure",
        "Ad hoc games (Monster Hunter Freedom Unite, Tekken 6, GTA Liberty City and Vice City Stories, Dissidia, Ridge Racer and more) meet other " +
            "players on the server you pick; popular servers relay the traffic, so no router setup is needed. Every player must pick the same server. " +
            "Infrastructure games (WipEout Pure and Pulse, MotorStorm Arctic Edge, Medal of Honor Heroes, SOCOM Fireteam Bravo, Syphon Filter Dark Mirror, " +
            "Metal Gear Solid Portable Ops, OutRun 2006, EA sports titles) use the revival servers PPSSPP lists for each game. Choose a nickname others " +
            "won't mistake for someone else."),
    GameCube("gamecube", GameSystem.GameCube, "GameCube", "Broadband adapter",
        "Built in: the game gets its own internet connection, with the DNS server you set. Phantasy Star Online Episode I & II and Episode III, and " +
            "Homeland, connect to community servers this way (the default is Schtserv's). XLink Kai: the game's LAN traffic goes to an XLink Kai engine on " +
            "a computer on the same Wi-Fi, which links it with other players. For the LAN games Mario Kart: Double Dash!!, Kirby Air Ride, 1080° Avalanche " +
            "and Homeland. XLink Kai needs its own free account, made on that computer."),
    Ds("nds", GameSystem.Ds, "Nintendo DS", "Nintendo Wi-Fi Connection",
        "DS games that used Nintendo Wi-Fi Connection (Mario Kart DS, the Pokémon games, Animal Crossing: Wild World, Tetris DS and many more) connect " +
            "to the community server you pick under Nintendo Wi-Fi. In the game, choose its Nintendo WFC option; the first time, the game makes a new " +
            "Wi-Fi login and friend code. Online DS games run on a second DS core (melonDS DS), which keeps your game's save but not its save states."),
    Wii("wii", GameSystem.Wii, "Wii", "Nintendo Wi-Fi Connection",
        "Wii games that used Nintendo Wi-Fi Connection connect to the community server you pick under Nintendo Wi-Fi. With WiiLink WFC, Mario Kart Wii " +
            "and about 300 other Wii discs are patched with WiiLink's own codes when they start. With the other servers, Wii games only get the DNS " +
            "server, which may not be enough.");

    companion object {
        fun of(system: GameSystem): OnlineConsole? = entries.firstOrNull { it.system == system }
    }
}

/** A PSP ad hoc server from PPSSPP's own list. */
data class AdhocServer(val host: String, val name: String, val detail: String)

/** A community server for Nintendo Wi-Fi Connection: a DNS server that answers Nintendo's names with its own servers. */
data class WfcServer(val id: String, val name: String, val dns: String, val site: String, val bestFor: String, val info: String,
                     /** DS games can use it. */ val ds: Boolean,
                     /** How Wii games use it: "wiilink" (WiiLink's patch codes at boot), "dns" (the DNS server alone) or "none". */ val wii: String) {
    val patchesWiiGames get() = wii == "wiilink"
    val wiiExperimental get() = wii == "dns"
    val supportsWii get() = wii == "wiilink" || wii == "dns"
}

class WfcList(val version: Int, val servers: List<WfcServer>)

object CommunityRules {
    const val NOTICE_KEY = "online.noticeAccepted"
    const val WFC_SERVER_KEY = "online.wfc.server"
    const val DEFAULT_WFC = "wiilink"
    const val CUSTOM = "custom"
    /** melonDS DS, the DS core with Wi-Fi to the internet (cores/build-melondsds.sh). */
    const val DS_CORE = "melondsds"

    const val NOTICE_TITLE = "Community servers"
    const val NOTICE_TEXT = "Online play connects to servers run by volunteers, not by Kestrel Lab and not by Nintendo, Sony or Sega. The server and " +
        "the other players can see your IP address, and they see the name you play under. Servers have their own rules and can go offline at any " +
        "time. Cheats, save-state loading, rewind and fast-forward are off while a game plays online."

    /** PPSSPP's own server list (assets/adhoc-servers.json), all of them relaying. socom.cc is PPSSPP's default. */
    val pspServers = listOf(
        AdhocServer("socom.cc", "Socom Adhoc Server", "France · PPSSPP's default · relay"),
        AdhocServer("psp.mgn.pub", "Madness Gaming Network", "Alaska, USA · relay"),
        AdhocServer("psi-hate.com", "Psi-Hate", "Minnesota, USA · relay"),
        AdhocServer("eahub.eu", "EA Nation Hub", "France · relay · mostly Medal of Honor Heroes 2 and Need for Speed"),
    )

    /** Schtserv's Phantasy Star Online server, Dolphin's default for the built-in adapter. */
    const val DEFAULT_GAMECUBE_DNS = "3.18.217.27"

    /** Every variable the patched cores read for these modes (flycast-0003, ppsspp-0003, dolphin-0009, dolphin-0012), and the
     *  name the host gives a core. Every start sets or clears all of them, so nothing from an earlier game carries over. */
    val ENVIRONMENT = listOf("KESTREL_DC_NETWORK", "KESTREL_PPSSPP_ADHOC_SERVER", "KESTREL_BBA_DNS", "KESTREL_BBA_XLINK_IP", "KESTREL_WFC_DNS",
        "KESTREL_WFC_GECKO_DIR", "KESTREL_USERNAME")

    fun key(console: OnlineConsole, name: String) = "online.${console.key}.$name"
    fun gameKey(id: String) = "online.game.$id"

    fun noticeAccepted(store: OnlineStore) = store.get(NOTICE_KEY) == "true"
    fun enabledForAll(store: OnlineStore, console: OnlineConsole) = store.get(key(console, "all")) == "true"
    fun gameChoice(store: OnlineStore, id: String): Boolean? = store.get(gameKey(id))?.toBooleanStrictOrNull()

    /** Whether the game starts online: its own choice, else Settings', and only once the note has been read. */
    fun isOn(store: OnlineStore, system: GameSystem, id: String): Boolean {
        val console = OnlineConsole.of(system) ?: return false
        if (!noticeAccepted(store)) return false
        return gameChoice(store, id) ?: enabledForAll(store, console)
    }

    // ---- Values the cores get --------------------------------------------------------------------------------------

    fun isIPv4(text: String): Boolean {
        val parts = text.split('.')
        return parts.size == 4 && parts.all { part -> part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } && part.toInt() <= 255 }
    }

    /** A public IPv4 address: not private, loopback, link-local, multicast or reserved. */
    fun isPublicIPv4(text: String): Boolean {
        if (!isIPv4(text)) return false
        val (a, b) = text.split('.').map { it.toInt() }
        return !(a == 0 || a == 10 || a == 127 || a >= 224 || (a == 169 && b == 254) || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 100 && b in 64..127))
    }

    /** A host name or address as typed: no scheme, path, port or spaces. Empty when it can't be one. */
    fun cleanHost(text: String): String {
        var host = text.trim().lowercase()
        host.indexOf("://").takeIf { it >= 0 }?.let { host = host.substring(it + 3) }
        host = host.takeWhile { it != '/' && it != ':' && it != ' ' }
        return if (host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }) host else ""
    }

    /** PPSSPP accepts a nickname of 3 to 16 letters, digits, dashes and underscores; anything else is dropped. */
    fun cleanPspNickname(text: String) = text.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }.take(16)

    fun pspNickname(store: OnlineStore): String? = cleanPspNickname(store.get(key(OnlineConsole.Psp, "nickname")).orEmpty()).takeIf { it.length >= 3 }

    /** The PSP ad hoc server host: the chosen one from PPSSPP's list, or the player's own. */
    fun pspServer(store: OnlineStore): String {
        val chosen = store.get(key(OnlineConsole.Psp, "server")).orEmpty()
        if (chosen == CUSTOM) return cleanHost(store.get(key(OnlineConsole.Psp, "customServer")).orEmpty())
        return if (pspServers.any { it.host == chosen }) chosen else pspServers[0].host
    }

    /** The PSP's Wi-Fi address, made once for this device: locally administered and unicast, never a real vendor's. */
    fun pspMacDigits(store: OnlineStore, random: java.util.Random = java.security.SecureRandom()): List<String> {
        var digits = store.get("online.psp.mac").orEmpty()
        if (digits.length != 12 || !digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
            val bytes = ByteArray(6).also(random::nextBytes)
            bytes[0] = ((bytes[0].toInt() and 0xFC) or 0x02).toByte()
            digits = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
            store.set("online.psp.mac", digits)
        }
        return digits.lowercase().map { it.toString() }
    }

    /** The id made once for this device from which melonDS DS makes the DS's Wi-Fi address. Never shown to other players. */
    fun dsUsername(store: OnlineStore, random: java.util.Random = java.security.SecureRandom()): String {
        var id = store.get("online.wfc.dsID").orEmpty()
        if (id.length != 16 || !id.all { it.isDigit() || it in 'a'..'f' }) {
            id = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            store.set("online.wfc.dsID", id)
        }
        return "kestrel-$id"
    }

    enum class Adapter(val key: String, val title: String, /** Dolphin's SP1 device. */ val sp1: String) {
        BuiltIn("builtIn", "Built in", "12"), XLink("xlink", "XLink Kai", "10")
    }

    fun gameCubeAdapter(store: OnlineStore) = Adapter.entries.firstOrNull { it.key == store.get(key(OnlineConsole.GameCube, "adapter")) } ?: Adapter.BuiltIn
    fun gameCubeDns(store: OnlineStore) = store.get(key(OnlineConsole.GameCube, "dns")).orEmpty().trim().takeIf(::isIPv4) ?: DEFAULT_GAMECUBE_DNS
    fun gameCubeXLinkIp(store: OnlineStore) = store.get(key(OnlineConsole.GameCube, "xlinkIP")).orEmpty().trim().takeIf(::isIPv4)

    // ---- The Nintendo Wi-Fi server list ----------------------------------------------------------------------------

    /** The list as the app's file has it (wfc-servers.json), or null when it isn't one. */
    fun parseWfc(text: String): WfcList? = runCatching {
        val root = Json.parseToJsonElement(text).jsonObject
        fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull.orEmpty()
        WfcList(root["version"]?.jsonPrimitive?.intOrNull ?: 0, root["servers"]!!.jsonArray.map { item ->
            val entry = item.jsonObject
            WfcServer(entry.text("id"), entry.text("name"), entry.text("dns"), entry.text("site"), entry.text("bestFor"), entry.text("info"),
                entry["ds"]?.jsonPrimitive?.booleanOrNull ?: false, entry.text("wii"))
        })
    }.getOrNull()

    /** The usable entries of a list: public addresses, known Wii modes, no repeated ids. */
    fun usable(list: WfcList): List<WfcServer> {
        val seen = HashSet<String>()
        return list.servers.filter { it.id.isNotEmpty() && it.name.isNotEmpty() && isPublicIPv4(it.dns) && it.wii in setOf("wiilink", "dns", "none") && seen.add(it.id) }
    }

    /** A downloaded list when it is at least as new as the app's own and has usable servers, else the app's own. */
    fun pick(bundled: WfcList?, downloaded: WfcList?): List<WfcServer> {
        if (downloaded != null && downloaded.version >= (bundled?.version ?: 0)) usable(downloaded).takeIf { it.isNotEmpty() }?.let { return it }
        return bundled?.let(::usable).orEmpty()
    }

    /** The server in use: the stored choice, else WiiLink WFC, else the first. */
    fun chosenWfc(store: OnlineStore, servers: List<WfcServer>): WfcServer? {
        val id = store.get(WFC_SERVER_KEY) ?: DEFAULT_WFC
        return servers.firstOrNull { it.id == id } ?: servers.firstOrNull { it.id == DEFAULT_WFC } ?: servers.firstOrNull()
    }

    /** Below the list: what the chosen server does for DS and Wii games. */
    fun wfcNote(server: WfcServer): String = listOfNotNull(
        if (!server.ds) "DS games can't use this server." else null,
        when {
            server.patchesWiiGames -> "Wii: Mario Kart Wii and about 300 other Wii discs are patched with WiiLink's codes when they start."
            server.wiiExperimental -> "Wii: only the DNS server is changed, which many Wii games need more than. For Mario Kart Wii, pick WiiLink WFC."
            else -> "Wii games can't use this server."
        }).joinToString(" ")

    // ---- Starting a game ---------------------------------------------------------------------------------------------

    /** The DS's two screens as melonDS DS lays them out, from the layout chosen for the usual DS core (DualScreens). */
    fun melonDsDsLayout(layout: ScreenLayout, swapped: Boolean) = when (layout) {
        ScreenLayout.SideBySide -> if (swapped) "right-left" else "left-right"
        ScreenLayout.BigAndSmall -> if (swapped) "hybrid-bottom" else "hybrid-top"
        else -> if (swapped) "bottom-top" else "top-bottom"
    }

    /**
     * The options a DS game starts with on melonDS DS: the built-in BIOS and firmware (no file of the player's), the
     * software renderer, the touch screen by finger, and the Wi-Fi address from this device's own id. Off, the emulated
     * Wi-Fi has no internet at all; on, its access point asks the chosen community server for every name.
     */
    fun dsOptions(server: WfcServer?, layout: ScreenLayout, swapped: Boolean): Map<String, String> {
        val options = mutableMapOf("melonds_console_mode" to "ds", "melonds_boot_mode" to "direct", "melonds_sysfile_mode" to "builtin",
            "melonds_render_mode" to "software", "melonds_touch_mode" to "touch", "melonds_show_cursor" to "disabled",
            "melonds_number_of_screen_layouts" to "1", "melonds_screen_layout1" to melonDsDsLayout(layout, swapped), "melonds_hybrid_small_screen" to "one",
            "melonds_screen_gap" to "0", "melonds_firmware_username" to "melonDS DS", "melonds_mac_address_mode" to "from-username",
            "melonds_network_mode" to "disabled", "melonds_firmware_wfc_dns" to "0.0.0.0")
        if (server != null && server.ds) {
            options["melonds_network_mode"] = "indirect"
            options["melonds_firmware_wfc_dns"] = server.dns
        }
        return options
    }

    /**
     * What one game starts with. `core`: the emulator, its library's name without lib and _libretro. `options` go on top
     * of the game's own; `environment` is every variable of [ENVIRONMENT], null to clear it.
     */
    class Launch(val on: Boolean, val core: String, val options: Map<String, String>, val environment: Map<String, String?>)

    /**
     * The launch of a game. `room`: it is played in a room (room-code play), which keeps all of this off and adds no option,
     * so a room plays exactly as before. `dsCore`: melonDS DS is in this build. `wiiPatches`: the folder of WiiLink's codes,
     * or null when there are none.
     */
    fun launch(system: GameSystem, game: String, store: OnlineStore, servers: List<WfcServer>, room: Boolean, dsCore: Boolean,
               wiiPatches: String?, layout: ScreenLayout = ScreenLayout.Stacked, swapped: Boolean = false): Launch {
        val environment = ENVIRONMENT.associateWith<String, String?> { null }.toMutableMap()
        if (room) return Launch(false, system.core, emptyMap(), environment)
        var on = isOn(store, system, game)
        val options = mutableMapOf<String, String>()
        var core = system.core
        when (system) {
            GameSystem.Dreamcast -> {
                // Off: no DCNet and no direct connection either (flycast-0003). UPnP is never used.
                options["reicast_dcnet"] = if (on) "enabled" else "disabled"
                options["reicast_upnp"] = "disabled"
                options["reicast_emulate_bba"] = if (on && store.get(key(OnlineConsole.Dreamcast, "bba")) == "true") "enabled" else "disabled"
                if (!on) environment["KESTREL_DC_NETWORK"] = "off"
            }
            GameSystem.Psp -> {
                // PPSSPP's WLAN: ad hoc games meet on the chosen server (ppsspp-0003); infrastructure games use the revival
                // servers in its infra-dns.json. Its own server and UPnP stay off. Off, no WLAN.
                options["ppsspp_enable_wlan"] = if (on) "enabled" else "disabled"
                options["ppsspp_enable_upnp"] = "disabled"
                options["ppsspp_enable_builtin_pro_ad_hoc_server"] = "disabled"
                if (on) {
                    environment["KESTREL_PPSSPP_ADHOC_SERVER"] = pspServer(store).ifEmpty { null }
                    pspMacDigits(store).forEachIndexed { index, digit -> options["ppsspp_change_mac_address%02d".format(index + 1)] = digit }
                    environment["KESTREL_USERNAME"] = pspNickname(store)
                }
            }
            GameSystem.GameCube -> {
                // XLink Kai without an address has nowhere to send the game's traffic: the adapter stays unplugged.
                val adapter = gameCubeAdapter(store)
                val xlink = gameCubeXLinkIp(store)
                val plugged = on && (adapter == Adapter.BuiltIn || xlink != null)
                options["dolphin_gc_sp1"] = if (plugged) adapter.sp1 else "255"
                if (plugged && adapter == Adapter.BuiltIn) environment["KESTREL_BBA_DNS"] = gameCubeDns(store)
                if (plugged && adapter == Adapter.XLink) environment["KESTREL_BBA_XLINK_IP"] = xlink
                on = plugged
            }
            GameSystem.Wii -> {
                // dolphin-0012: Nintendo's names are looked up at the chosen community server only; unset, not at all.
                val server = chosenWfc(store, servers)?.takeIf { on && it.supportsWii }
                if (server != null) {
                    environment["KESTREL_WFC_DNS"] = server.dns
                    if (server.patchesWiiGames) environment["KESTREL_WFC_GECKO_DIR"] = wiiPatches
                }
                on = server != null
            }
            GameSystem.Ds -> {
                // Online, a DS game runs on melonDS DS; the usual DS core has no Wi-Fi to the internet.
                val server = chosenWfc(store, servers)?.takeIf { on && dsCore && it.ds }
                if (server != null) {
                    core = DS_CORE
                    options += dsOptions(server, layout, swapped)
                    environment["KESTREL_USERNAME"] = dsUsername(store)
                }
                on = server != null
            }
            else -> on = false
        }
        return Launch(on, core, options, environment)
    }
}
