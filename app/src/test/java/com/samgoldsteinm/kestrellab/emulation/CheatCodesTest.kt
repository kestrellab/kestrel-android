package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Every code here is made up for the test: the formats are the emulators', the numbers are ours.
class CheatCodesTest {
    private fun ok(system: GameSystem, code: String) = CheatCodes.canonical(system, code)

    @Test fun nesTakesGameGenieProActionReplayAndAddresses() {
        assertEquals("SXIOPO", ok(GameSystem.Nes, "sxiopo"))
        assertEquals("AEUZPLGA", ok(GameSystem.Nes, "AEUZPLGA"))
        assertEquals("0300:09+0301?05:09", ok(GameSystem.Nes, "0300:09\n0301?05:09"))
        assertNull(ok(GameSystem.Nes, "SXIOPQ")) // Q isn't a Game Genie letter
        assertNull(ok(GameSystem.Nes, "0300:9"))
    }

    @Test fun superNesTakesGameGenieAndProActionReplay() {
        assertEquals("C2B4-6F0D+7E0DBF63", ok(GameSystem.Snes, "C2B4-6F0D\n7E0DBF63"))
        assertNull(ok(GameSystem.Snes, "C2B46F0"))
    }

    @Test fun genesisTakesGameGenieAndEvenAddresses() {
        assertEquals("RFAA-A6VR", ok(GameSystem.Genesis, "rfaa-a6vr"))
        assertEquals("ALBA-CL2A", ok(GameSystem.Genesis, "ALBA-CL2A")) // L is a Genesis Game Genie letter
        assertEquals("FF0A3C:0009", ok(GameSystem.Genesis, "FF0A3C 0009"))
        assertEquals("FF0A3C:0009", ok(GameSystem.SegaCd, "FF0A3C-0009"))
        assertNull(ok(GameSystem.Genesis, "FF0A3D:0009")) // odd: clownmdemu refuses it
        assertNull(ok(GameSystem.Genesis, "RFAA-A6UR")) // U isn't one
    }

    @Test fun segaEightBitTakesGameGenieAndProActionReplay() {
        assertEquals("00C00A05", ok(GameSystem.MasterSystem, "00C00A05"))
        assertEquals("00C0-0A05", ok(GameSystem.GameGear, "00C0-0A05"))
        assertEquals("3A7-24B-2AA", ok(GameSystem.Sg1000, "3a7-24b-2aa"))
        assertNull(ok(GameSystem.MasterSystem, "12C00A05")) // Pro Action Replay codes begin with 00
    }

    @Test fun gameBoysTakeGameSharkAndGameGenie() {
        assertEquals("01FF16D0", ok(GameSystem.GameBoy, "01ff16d0"))
        assertEquals("00A-17B-C49", ok(GameSystem.GameBoyColor, "00A-17B-C49"))
        assertNull(ok(GameSystem.GameBoy, "01FF16D"))
    }

    @Test fun gameBoyAdvanceGetsTheSpaceMgbaWants() {
        assertEquals("82025D78 03E7", ok(GameSystem.GameBoyAdvance, "82025D7803E7"))
        assertEquals("1A2B3C4D 5E6F7081+11112222 3333", ok(GameSystem.GameBoyAdvance, "1A2B3C4D 5E6F7081\n11112222\n3333"))
        assertNull(ok(GameSystem.GameBoyAdvance, "82025D78 03E"))
    }

    @Test fun n64AndPlayStationTakeGameShark() {
        assertEquals("8033B21E 0008+8033B21F 0001", ok(GameSystem.N64, "8033b21e 0008\n8033B21F 0001"))
        assertEquals("80012345 0063", ok(GameSystem.Ps1, "80012345 0063"))
        assertNull(ok(GameSystem.Ps1, "80012345 063"))
    }

    @Test fun dsActionReplayKeepsWholePairsAndKnownOps() {
        assertEquals("02123456 000003E7+12123458 00000001", ok(GameSystem.Ds, "02123456 000003E7\n12123458 00000001"))
        assertNull(ok(GameSystem.Ds, "02123456"))
        assertNull(ok(GameSystem.Ds, "C1000000 00000000")) // a loop melonDS's patch doesn't run
        // E: a block of data whose rows must all be there.
        assertEquals("E2000000 00000008+11111111 22222222", ok(GameSystem.Ds, "E2000000 00000008\n11111111 22222222"))
        assertNull(ok(GameSystem.Ds, "E2000000 00000010\n11111111 22222222"))
    }

    @Test fun dolphinTakesOnlyPlainMem1Writes() {
        assertEquals("00123456 000000FF+02123456 0000FFFF+04123458 12345678",
            ok(GameSystem.GameCube, "00123456 000000FF\n02123456 0000FFFF\n04123458 12345678"))
        assertNull(ok(GameSystem.Wii, "00123456 00000100")) // an 8-bit write of more than a byte
        assertNull(ok(GameSystem.GameCube, "04123457 00000001")) // unaligned
        assertNull(ok(GameSystem.GameCube, "06123456 00000001")) // not a plain write
        assertArrayEquals(intArrayOf(0x04123458, 0x12345678), CheatCodes.dolphinWords("04123458 12345678"))
    }

    @Test fun pspTakesCwCheatWritesWithOrWithoutL() {
        assertEquals("20012340 0000270F+00012345 00000063", ok(GameSystem.Psp, "_L 0x20012340 0x0000270F\n_L 0x00012345 0x00000063"))
        assertNull(ok(GameSystem.Psp, "30012340 00000001"))
        assertNull(ok(GameSystem.Psp, "_L 0x20012341 0x0000270F")) // unaligned 32-bit write
        assertNull(ok(GameSystem.Psp, "_L 0x20012340"))
    }

    @Test fun threeDsTakesGatewayWritesInsideItsMemory() {
        assertEquals("D3000000 08000000\n00001000 000003E7\nD2000000 00000000",
            ok(GameSystem.N3ds, "D3000000 08000000\n00001000 000003e7\nD2000000 00000000"))
        assertNull(ok(GameSystem.N3ds, "00001000 000003E7")) // address 0x1000: not the game's memory
        assertNull(ok(GameSystem.N3ds, "D3000000 08000000")) // nothing written
        assertNull(ok(GameSystem.N3ds, "D3000000 08000000\n30001000 00000001")) // a condition this engine doesn't run
    }

    @Test fun dreamcastAndMemoryConsolesTakeOffsetsAndValues() {
        assertEquals("001000:00FF", ok(GameSystem.Dreamcast, "1000:00ff"))
        assertNull(ok(GameSystem.Dreamcast, "1000:0FF"))
        assertNull(ok(GameSystem.Dreamcast, "FFFFFF:00FF")) // past the end of its 16 MiB
        assertEquals("0000C2:63+0000C3:0102", ok(GameSystem.PcEngine, "C2:63\nC3:0102"))
        val payload = CheatCodes.payload(GameSystem.Lynx, listOf(Cheat("Lives", "00C2:63", enabled = true), Cheat("Off", "0010:01")))
        assertArrayEquals(intArrayOf(0xC2, 1, 0x63), payload.words)
    }

    @Test fun consolesWithoutCheatsSayNone() {
        assertNull(CheatCodes.way(GameSystem.Ps2))
        assertNull(CheatCodes.way(GameSystem.Xbox))
        assertNull(ok(GameSystem.Vita, "00000000 00000000"))
        assertEquals("", CheatCodes.help(GameSystem.WiiU))
    }

    @Test fun lineByLineConsolesSendEachCodeOnItsOwn() {
        val cheats = listOf(Cheat("Two", "SXIOPO+AEUZPLGA", enabled = true), Cheat("Off", "0300:09"))
        assertEquals(listOf("SXIOPO", "AEUZPLGA"), CheatCodes.payload(GameSystem.Nes, cheats).codes.toList())
        val gba = listOf(Cheat("One", "1A2B3C4D 5E6F7081+11112222 3333", enabled = true))
        assertEquals(listOf("1A2B3C4D 5E6F7081+11112222 3333"), CheatCodes.payload(GameSystem.GameBoyAdvance, gba).codes.toList())
    }

    @Test fun limitsOfTheEmulators() {
        val many = (0..64).map { Cheat("C$it", "D3000000 08000000\n00001000 000003E7", enabled = true) }
        assertTrue(CheatCodes.tooMany(GameSystem.N3ds, many))
        assertFalse(CheatCodes.tooMany(GameSystem.N3ds, many.take(64)))
    }

    @Test fun retroArchChtFilesKeepTheCodesTheEmulatorTakes() {
        val cht = """
            cheats = 3

            cheat0_desc = "Infinite Lives"
            cheat0_code = "SXIOPO"
            cheat0_enable = false

            cheat1_desc = "Broken"
            cheat1_code = "NOT A CODE"

            cheat2_desc = ""
            cheat2_code = "0300:09+0301:01"
        """.trimIndent()
        val found = CheatCodes.parse(cht, GameSystem.Nes)
        assertEquals(listOf("Infinite Lives", "Cheat 3"), found.map { it.name })
        assertEquals(listOf("SXIOPO", "0300:09+0301:01"), found.map { it.code })
    }

    @Test fun dreamcastChtTakesConstantWritesAndTurnsBigEndianRound() {
        val cht = """
            cheats = 2
            cheat0_desc = "Max Money"
            cheat0_handler = 1
            cheat0_cheat_type = 1
            cheat0_memory_search_size = 4
            cheat0_address = 0x1000
            cheat0_value = 0x1234
            cheat0_big_endian = true
            cheat1_desc = "Code"
            cheat1_code = "1234"
        """.trimIndent()
        assertEquals(listOf("001000:3412"), CheatCodes.parse(cht, GameSystem.Dreamcast).map { it.code })
        val conditional = cht + "\ncheat2_handler = 1\ncheat2_cheat_type = 4\n"
        assertTrue(CheatCodes.parse(conditional, GameSystem.Dreamcast).isEmpty())
    }

    @Test fun pspIniPicksTheDiscsCodes() {
        val ini = """
            _S ULUS-12345
            _G Made Up Game
            _C0 Infinite Health
            _L 0x20012340 0x0000270F
            _S ULES-54321
            _C0 Other Game's Code
            _L 0x00012345 0x00000063
        """.trimIndent()
        assertEquals(listOf("Infinite Health"), CheatCodes.parse(ini, GameSystem.Psp, discId = "ULUS12345").map { it.name })
        assertTrue(CheatCodes.parse(ini, GameSystem.Psp).isEmpty()) // two games and no disc to choose by
    }

    @Test fun dolphinIniReadsActionReplayAndGecko() {
        val ini = """
            [OnFrame]
            ${'$'}Not a cheat
            0x80001234:dword:0x60000000
            [ActionReplay]
            ${'$'}Max Rings
            04123458 0000270F
            ${'$'}Encrypted
            ABCD-EFGH-IJKL
            [Gecko]
            ${'$'}Moon Jump
            02123456 0000FFFF
        """.trimIndent()
        assertEquals(listOf("Max Rings", "Moon Jump"), CheatCodes.parse(ini, GameSystem.GameCube).map { it.name })
    }

    @Test fun gatewayTxtKeepsWholeEntries() {
        val txt = """
            [Max Coins]
            D3000000 08000000
            00001000 000003E7
            D2000000 00000000
            [Conditional]
            D3000000 08000000
            30001000 00000001
            *A note
        """.trimIndent()
        assertEquals(listOf("Max Coins"), CheatCodes.parse(txt, GameSystem.N3ds).map { it.name })
    }

    @Test fun catalogMatchesPutTheTitleFirst() {
        val catalog = listOf("Made Up Quest II (USA).cht", "Super Made Up Quest (Europe).cht", "Made Up Quest (USA) (Rev 1).cht", "Other (Japan).cht")
        assertEquals(listOf("Made Up Quest (USA) (Rev 1).cht", "Made Up Quest II (USA).cht", "Super Made Up Quest (Europe).cht"),
            CheatCodes.matches(catalog, "Made Up Quest"))
        assertEquals(listOf("Other (Japan).cht"), CheatCodes.matches(catalog, "othe"))
        assertTrue(CheatCodes.matches(catalog, "  ").isEmpty())
        assertEquals("Made Up Quest", CheatCodes.query("Made Up Quest (USA) [!]"))
        assertEquals(listOf("creme", "brulee"), CheatCodes.words("Crème Brûlée"))
    }

    @Test fun shownNamesPutEntitiesBack() {
        assertEquals("Kes's \"Big\" <Jump> & more", Cheat("Kes&apos;s &quot;Big&quot; &lt;Jump&gt; &amp; more", "X").shownName)
    }
}
