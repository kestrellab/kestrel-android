package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PackPlanTest {
    private fun problem(block: () -> Unit): String {
        try { block() } catch (e: PackPlan.Problem) { return e.message!! }
        fail("no problem")
        throw IllegalStateException()
    }

    @Test fun aPackInAFolderNamedWithTheIdGoesUnderIt() {
        val plan = PackPlan.plan(listOf("Kestrel HD v2/GKLE01/ui/tex1_64x64_aaaa_5.png", "Kestrel HD v2/GKLE01/tex1_32x32_bbbb_14.dds",
            "Kestrel HD v2/readme.txt", "Kestrel HD v2/preview.jpg"), GameSystem.GameCube, "GKLE01")
        assertEquals("GKLE01", plan.id)
        assertEquals(listOf("Kestrel HD v2/GKLE01/ui/tex1_64x64_aaaa_5.png" to "ui/tex1_64x64_aaaa_5.png",
            "Kestrel HD v2/GKLE01/tex1_32x32_bbbb_14.dds" to "tex1_32x32_bbbb_14.dds"), plan.files)
        assertEquals(2, plan.left)
    }

    @Test fun theThreeLetterFolderAndDolphinsOwnLayoutWork() {
        assertEquals("GKL", PackPlan.plan(listOf("GKL/tex1_1.png"), GameSystem.GameCube, "GKLE01").id)
        val plan = PackPlan.plan(listOf("User/Load/Textures/GKLE01/a/tex1_1.png"), GameSystem.GameCube, "GKLE01")
        assertEquals("a/tex1_1.png", plan.files.single().second)
    }

    @Test fun aPackWithNoIdTakesTheGamesAndLosesItsWrapper() {
        val plan = PackPlan.plan(listOf("My pack/inner/tex1_1.png", "My pack/inner/sub/tex1_2.png", "__MACOSX/My pack/._tex1_1.png", "My pack/.DS_Store"),
            GameSystem.GameCube, "GKLE01")
        assertEquals("GKLE01", plan.id)
        assertEquals(listOf("tex1_1.png", "sub/tex1_2.png"), plan.files.map { it.second })
    }

    @Test fun anotherRegionOrGameIsSaidPlainly() {
        assertTrue(problem { PackPlan.plan(listOf("GKLP01/tex1_1.png"), GameSystem.GameCube, "GKLE01") }.contains("another region"))
        assertTrue(problem { PackPlan.plan(listOf("GZZE01/tex1_1.png"), GameSystem.GameCube, "GKLE01") }.contains("not this one"))
    }

    @Test fun withNoIdAnywhereThePlayerIsTold() {
        assertTrue(problem { PackPlan.plan(listOf("pack/tex1_1.png"), GameSystem.GameCube, null) }.contains("couldn't tell"))
        assertEquals("GKLE01", PackPlan.plan(listOf("pack/GKLE01/tex1_1.png"), GameSystem.GameCube, null).id)
    }

    @Test fun picturesDolphinWouldNotReadAreRefused() {
        assertTrue(problem { PackPlan.plan(listOf("GKLE01/readme.txt"), GameSystem.GameCube, "GKLE01") }.contains("no textures"))
        assertTrue(problem { PackPlan.plan(listOf("GKLE01/kart.png"), GameSystem.GameCube, "GKLE01") }.contains("tex1_"))
    }

    @Test fun pathsThatClimbOutAreDropped() {
        assertNull(PackPlan.clean("../x/tex1_1.png"))
        assertEquals("a/b.png", PackPlan.clean("a\\b.png"))
        val plan = PackPlan.plan(listOf("../evil/tex1_1.png", "GKLE01/tex1_2.png"), GameSystem.GameCube, "GKLE01")
        assertEquals(listOf("tex1_2.png"), plan.files.map { it.second })
    }

    @Test fun otherConsolesKeepTheirOwnFiles() {
        val psp = PackPlan.plan(listOf("ULUS99999/textures.ini", "ULUS99999/a.png", "ULUS99999/notes.txt"), GameSystem.Psp, null)
        assertEquals("ULUS99999", psp.id)
        assertEquals(listOf("textures.ini", "a.png"), psp.files.map { it.second })
        assertEquals("0004000000ABCD00", PackPlan.plan(listOf("0004000000ABCD00/a.png"), GameSystem.N3ds, null).id)
    }

    @Test fun aPickIsKnownAsAPackOrNot() {
        assertEquals(GameSystem.GameCube to "GKLE01", PackPlan.guess(listOf("x/GKLE01/tex1_1.png", "x/GKLE01/tex1_2.png")))
        assertEquals(GameSystem.GameCube to null, PackPlan.guess(listOf("tex1_1.png")))
        assertEquals(GameSystem.Psp to "ULUS99999", PackPlan.guess(listOf("ULUS99999/a.png")))
        assertNull(PackPlan.guess(listOf("Copper Wings.gba")))
        assertNull(PackPlan.guess(listOf("game.iso", "cover.png")))
        assertNull(PackPlan.guess(listOf("SAVEDATA/ULUS99999/PARAM.SFO", "SAVEDATA/ULUS99999/ICON0.PNG", "SAVEDATA/ULUS99999/DATA.BIN")))
    }

    @Test fun anN64NameIsReadInEveryByteOrder() {
        val big = ByteArray(0x40).also { it[0] = 0x80.toByte(); it[1] = 0x37; it[2] = 0x12; it[3] = 0x40 }
        "KESTREL: TEST".toByteArray().copyInto(big, 0x20)
        for (i in 0x2D until 0x34) big[i] = 0x20
        assertEquals("KESTREL- TEST", PackPlan.n64Name(big))
        val swapped = ByteArray(0x40) { big[it xor 1] }
        assertEquals("KESTREL- TEST", PackPlan.n64Name(swapped))
        val little = ByteArray(0x40) { big[(it and 3.inv()) + 3 - (it and 3)] }
        assertEquals("KESTREL- TEST", PackPlan.n64Name(little))
        assertNull(PackPlan.n64Name(ByteArray(0x40)))
    }

    @Test fun a3dsTitleIdIsReadFromItsHeader() {
        val header = ByteArray(0x200)
        "NCSD".toByteArray().copyInto(header, 0x100)
        longArrayOf(0x00, 0xCD, 0xAB, 0x00, 0x00, 0x00, 0x04, 0x00).forEachIndexed { i, b -> header[0x108 + i] = b.toByte() }
        assertEquals("0004000000ABCD00", PackPlan.n3dsTitle(header))
        assertNull(PackPlan.n3dsTitle(ByteArray(0x200)))
    }
}
