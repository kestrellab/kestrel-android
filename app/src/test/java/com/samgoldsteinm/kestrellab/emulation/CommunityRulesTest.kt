package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommunityRulesTest {
    /** The app's own server list, as it ships. */
    private val shipped = CommunityRules.parseWfc(File("src/main/assets/online/wfc-servers.json").readText())!!
    private val servers = CommunityRules.usable(shipped)

    private fun store(vararg pairs: Pair<String, String>) = MapStore(mutableMapOf(*pairs))
    private fun launch(system: GameSystem, store: OnlineStore, room: Boolean = false, dsCore: Boolean = true) =
        CommunityRules.launch(system, "game", store, servers, room, dsCore, "/patches")

    @Test fun theShippedListIsWholeAndNamesNoNintendoAddress() {
        assertEquals(listOf("wiimmfi", "wiilink", "altwfc", "pkmnclassic"), servers.map { it.id })
        assertTrue(servers.all { CommunityRules.isPublicIPv4(it.dns) })
        assertEquals("wiilink", CommunityRules.chosenWfc(store(), servers)?.id)
    }

    @Test fun everythingIsOffUntilTheNoteIsRead() {
        val choices = store("online.dreamcast.all" to "true", "online.nds.all" to "true")
        assertFalse(CommunityRules.isOn(choices, GameSystem.Dreamcast, "game"))
        choices.set(CommunityRules.NOTICE_KEY, "true")
        assertTrue(CommunityRules.isOn(choices, GameSystem.Dreamcast, "game"))
        // A game's own choice wins over Settings'.
        choices.set(CommunityRules.gameKey("game"), "false")
        assertFalse(CommunityRules.isOn(choices, GameSystem.Dreamcast, "game"))
        assertFalse(CommunityRules.isOn(choices, GameSystem.Nes, "game"))
    }

    @Test fun offTheDreamcastHasNoNetworkAtAll() {
        val off = launch(GameSystem.Dreamcast, store())
        assertFalse(off.on)
        assertEquals("disabled", off.options["reicast_dcnet"])
        assertEquals("disabled", off.options["reicast_upnp"])
        assertEquals("off", off.environment["KESTREL_DC_NETWORK"])
        val on = launch(GameSystem.Dreamcast, store(CommunityRules.NOTICE_KEY to "true", "online.dreamcast.all" to "true", "online.dreamcast.bba" to "true"))
        assertTrue(on.on)
        assertEquals("enabled", on.options["reicast_dcnet"])
        assertEquals("enabled", on.options["reicast_emulate_bba"])
        assertNull(on.environment["KESTREL_DC_NETWORK"])
    }

    @Test fun thePspGetsItsServerNicknameAndOneAddress() {
        val choices = store(CommunityRules.NOTICE_KEY to "true", "online.psp.all" to "true", "online.psp.server" to "psp.mgn.pub", "online.psp.nickname" to "Kes trel!")
        val on = launch(GameSystem.Psp, choices)
        assertEquals("enabled", on.options["ppsspp_enable_wlan"])
        assertEquals("disabled", on.options["ppsspp_enable_builtin_pro_ad_hoc_server"])
        assertEquals("psp.mgn.pub", on.environment["KESTREL_PPSSPP_ADHOC_SERVER"])
        assertEquals("Kestrel", CommunityRules.pspNickname(store("online.psp.nickname" to CommunityRules.cleanPspNickname("Kes trel!"))))
        val mac = (1..12).map { on.options["ppsspp_change_mac_address%02d".format(it)] }.joinToString("")
        assertEquals(12, mac.length)
        // Locally administered and unicast, and the same next time.
        assertEquals(2, mac.substring(0, 2).toInt(16) and 3)
        assertEquals(mac, (1..12).map { launch(GameSystem.Psp, choices).options["ppsspp_change_mac_address%02d".format(it)] }.joinToString(""))
        // A server of the player's own: only the host name; an unknown one from the list: PPSSPP's default.
        assertEquals("my.server.example", CommunityRules.pspServer(store("online.psp.server" to "custom", "online.psp.customServer" to "http://My.Server.example:27312/x")))
        assertEquals("socom.cc", CommunityRules.pspServer(store("online.psp.server" to "elsewhere")))
        assertEquals("disabled", launch(GameSystem.Psp, store()).options["ppsspp_enable_wlan"])
    }

    @Test fun theGameCubesAdapterIsPluggedOnlyWithSomewhereToGo() {
        val built = launch(GameSystem.GameCube, store(CommunityRules.NOTICE_KEY to "true", "online.gamecube.all" to "true"))
        assertEquals("12", built.options["dolphin_gc_sp1"])
        assertEquals(CommunityRules.DEFAULT_GAMECUBE_DNS, built.environment["KESTREL_BBA_DNS"])
        val xlink = store(CommunityRules.NOTICE_KEY to "true", "online.gamecube.all" to "true", "online.gamecube.adapter" to "xlink")
        assertEquals("255", launch(GameSystem.GameCube, xlink).options["dolphin_gc_sp1"])
        xlink.set("online.gamecube.xlinkIP", "192.168.1.20")
        assertEquals("10", launch(GameSystem.GameCube, xlink).options["dolphin_gc_sp1"])
        assertEquals("192.168.1.20", launch(GameSystem.GameCube, xlink).environment["KESTREL_BBA_XLINK_IP"])
        assertEquals("255", launch(GameSystem.GameCube, store()).options["dolphin_gc_sp1"])
    }

    @Test fun aRoomGetsNoOptionAndEveryVariableCleared() {
        val choices = store(CommunityRules.NOTICE_KEY to "true", "online.gamecube.all" to "true")
        val room = launch(GameSystem.GameCube, choices, room = true)
        assertFalse(room.on)
        assertTrue(room.options.isEmpty())
        assertEquals("dolphin", room.core)
        assertEquals(CommunityRules.ENVIRONMENT.toSet(), room.environment.keys)
        assertTrue(room.environment.values.all { it == null })
    }

    @Test fun theDsGoesOnlineOnMelonDsDsThroughTheChosenServer() {
        val choices = store(CommunityRules.NOTICE_KEY to "true", "online.nds.all" to "true", CommunityRules.WFC_SERVER_KEY to "wiimmfi")
        val on = launch(GameSystem.Ds, choices)
        assertEquals("melondsds", on.core)
        assertEquals("indirect", on.options["melonds_network_mode"])
        assertEquals("95.217.77.181", on.options["melonds_firmware_wfc_dns"])
        assertTrue(on.environment["KESTREL_USERNAME"]!!.matches(Regex("kestrel-[0-9a-f]{16}")))
        // Without melonDS DS, or off, the usual DS core and no network.
        assertEquals("melonds", launch(GameSystem.Ds, choices, dsCore = false).core)
        val off = launch(GameSystem.Ds, store())
        assertEquals("melonds", off.core)
        assertTrue(off.options.isEmpty())
        assertEquals("disabled", CommunityRules.dsOptions(null, ScreenLayout.Stacked, false)["melonds_network_mode"])
        assertEquals("bottom-top", CommunityRules.dsOptions(null, ScreenLayout.Automatic, true)["melonds_screen_layout1"])
    }

    @Test fun theWiiGetsTheDnsServerAndWiiLinksCodesOnlyFromWiiLink() {
        val choices = store(CommunityRules.NOTICE_KEY to "true", "online.wii.all" to "true")
        val wiilink = launch(GameSystem.Wii, choices)
        assertEquals("167.235.229.36", wiilink.environment["KESTREL_WFC_DNS"])
        assertEquals("/patches", wiilink.environment["KESTREL_WFC_GECKO_DIR"])
        choices.set(CommunityRules.WFC_SERVER_KEY, "altwfc")
        val alt = launch(GameSystem.Wii, choices)
        assertEquals("172.104.88.237", alt.environment["KESTREL_WFC_DNS"])
        assertNull(alt.environment["KESTREL_WFC_GECKO_DIR"])
        assertNull(launch(GameSystem.Wii, store()).environment["KESTREL_WFC_DNS"])
    }

    @Test fun aListWithPrivateOrRepeatedAddressesKeepsOnlyTheGoodOnes() {
        val text = """{"version": 9, "servers": [
            {"id": "a", "name": "A", "dns": "192.168.1.1", "ds": true, "wii": "dns"},
            {"id": "b", "name": "B", "dns": "8.8.8.8", "ds": true, "wii": "strange"},
            {"id": "c", "name": "C", "dns": "1.2.3.4", "ds": false, "wii": "none"},
            {"id": "c", "name": "C again", "dns": "1.2.3.5", "ds": true, "wii": "none"}]}"""
        val list = CommunityRules.parseWfc(text)!!
        assertEquals(listOf("c"), CommunityRules.usable(list).map { it.id })
        assertEquals(listOf("c"), CommunityRules.pick(shipped, list).map { it.id })
        // An older or empty download doesn't replace the app's own.
        assertEquals(servers, CommunityRules.pick(shipped, WfcList(0, list.servers)))
        assertEquals(servers, CommunityRules.pick(shipped, WfcList(9, emptyList())))
        assertNull(CommunityRules.parseWfc("not a list"))
        assertFalse(CommunityRules.isPublicIPv4("100.64.0.1"))
        assertFalse(CommunityRules.isIPv4("1.2.3"))
        assertFalse(CommunityRules.isIPv4("1.2.3.256"))
    }
}
