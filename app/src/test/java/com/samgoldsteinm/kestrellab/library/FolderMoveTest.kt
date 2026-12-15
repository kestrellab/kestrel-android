package com.samgoldsteinm.kestrellab.library

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** FolderMove with files made here: nothing is lost whatever happens, and a stopped move carries on. */
class FolderMoveTest {
    @get:Rule val temp = TemporaryFolder()

    private fun make(root: File, path: String, text: String, date: Long = 1_700_000_000_000L): File =
        File(root, path).apply { parentFile.mkdirs(); writeText(text); setLastModified(date) }

    private fun tree(root: File): Map<String, String> = FolderMove.files(root).associate { (file, path) -> path to file.readText() }

    private val roomy = { Long.MAX_VALUE / 2 }

    @Test fun everythingIsCopiedThenTheOldFilesGo() {
        val old = temp.newFolder("old")
        val new = File(temp.root, "new")
        make(old, "scph5501.bin", "bios")
        make(old, "pcsx2/bios/My PS2.bin", "ps2")
        make(old, "GameCube and Wii/GALE01/tex1.png", "texture")
        assertEquals(FolderMove.Copied.Done, FolderMove.copyAll(old, new, roomy))
        assertEquals("the old folder is untouched until the switch", 3, FolderMove.files(old).size)
        assertEquals(tree(old), tree(new))
        assertEquals("dates are kept", 1_700_000_000_000L, File(new, "scph5501.bin").lastModified())
        val told = mutableListOf<String>()
        assertEquals(0, FolderMove.finish(old, new, { from, to -> told += "${from.name}>${to.parentFile.name}"; assertTrue("told before it goes", from.exists()) }))
        assertFalse("the old folder is gone", old.exists())
        assertEquals(3, told.size)
        assertEquals(mapOf("scph5501.bin" to "bios", "pcsx2/bios/My PS2.bin" to "ps2", "GameCube and Wii/GALE01/tex1.png" to "texture"), tree(new))
        assertFalse("its list of copies goes too", File(new, FolderMove.JOURNAL).exists())
    }

    @Test fun withoutRoomNothingIsCopied() {
        val old = temp.newFolder("old")
        val new = File(temp.root, "new")
        make(old, "big.bin", "x".repeat(1000))
        val result = FolderMove.copyAll(old, new, { Places.MARGIN + 10 })
        assertEquals(FolderMove.Copied.NoRoom(1000, Places.MARGIN + 10), result)
        assertTrue(FolderMove.files(new).isEmpty())
        assertEquals("the old one is still whole", "x".repeat(1000), File(old, "big.bin").readText())
    }

    @Test fun aStoppedCopyCarriesOnAndLeavesTheOldFolderWhole() {
        val old = temp.newFolder("old")
        val new = File(temp.root, "new")
        make(old, "a.bin", "first")
        make(old, "b.bin", "second")
        make(old, "c.bin", "third")
        var blocks = 0
        val stop = { if (++blocks > 3) throw IOException("stopped") }
        runCatching { FolderMove.copyAll(old, new, roomy, check = stop) }
        assertEquals("nothing of the old folder went", 3, FolderMove.files(old).size)
        assertTrue("no half-written file is left in place", FolderMove.files(new).all { (file, path) -> file.readText() == File(old, path).readText() })
        assertTrue("nor a .part", new.walk().none { it.name.endsWith(".part") })
        assertEquals(FolderMove.Copied.Done, FolderMove.copyAll(old, new, roomy))
        assertEquals(tree(old), tree(new))
    }

    @Test fun aFileChangedAfterItWasCopiedIsCopiedAgain() {
        val old = temp.newFolder("old")
        val new = File(temp.root, "new")
        make(old, "save.bin", "v1")
        FolderMove.copyAll(old, new, roomy)
        make(old, "save.bin", "v2", date = 1_700_000_100_000L)
        assertEquals(FolderMove.Copied.Done, FolderMove.copyAll(old, new, roomy))
        assertEquals("its own earlier copy is replaced, not kept beside", mapOf("save.bin" to "v2"), tree(new))
    }

    @Test fun thePlayersOwnFileOfTheSameNameIsNeverReplaced() {
        val old = temp.newFolder("old")
        val new = temp.newFolder("new")
        make(old, "Manual.pdf", "the app's")
        make(new, "Manual.pdf", "the player's", date = 1_600_000_000_000L)
        FolderMove.copyAll(old, new, roomy)
        FolderMove.finish(old, new)
        assertEquals(mapOf("Manual.pdf" to "the player's", "Manual (2).pdf" to "the app's"), tree(new))
    }

    @Test fun aFileWrittenToTheOldFolderAfterTheSwitchIsBroughtIn() {
        val old = temp.newFolder("old")
        val new = File(temp.root, "new")
        make(old, "a.bin", "a")
        FolderMove.copyAll(old, new, roomy)
        make(old, "late.bin", "late")
        // Changed in the new folder after the switch: the new one stays, the old one comes in beside it.
        make(new, "a.bin", "changed", date = 1_700_000_200_000L)
        make(old, "a.bin", "a")
        assertEquals(0, FolderMove.finish(old, new))
        assertEquals(mapOf("a.bin" to "changed", "a (2).bin" to "a", "late.bin" to "late"), tree(new))
        assertFalse(old.exists())
    }

    @Test fun linksAreNeitherFollowedNorCopied() {
        val old = temp.newFolder("old")
        val new = File(temp.root, "new")
        val packs = temp.newFolder("packs")
        make(packs, "tex.png", "texture")
        make(old, "bios.bin", "bios")
        val link = File(old, "Mupen64plus/hires_texture")
        link.parentFile.mkdirs()
        val linked = runCatching { Files.createSymbolicLink(link.toPath(), packs.toPath()) }.isSuccess
        assertEquals(FolderMove.Copied.Done, FolderMove.copyAll(old, new, roomy))
        assertEquals(mapOf("bios.bin" to "bios"), tree(new))
        FolderMove.finish(old, new)
        assertFalse(old.exists())
        assertTrue("what a link pointed to is untouched", File(packs, "tex.png").readText() == "texture")
        if (linked) {
            val again = File(temp.root, "again/hires_texture").apply { parentFile.mkdirs() }
            Files.createSymbolicLink(again.toPath(), packs.toPath())
            FolderMove.deleteTree(again.parentFile)
            assertFalse(again.parentFile.exists())
            assertTrue("deleting a tree deletes the link, never what it points to", File(packs, "tex.png").isFile)
        }
    }

    @Test fun partFilesAreLeftOut() {
        val old = temp.newFolder("old")
        make(old, "a.bin", "a")
        make(old, "b.bin.part", "half")
        assertEquals(listOf("a.bin"), FolderMove.files(old).map { it.second })
    }

    @Test fun moveFileRenamesOnTheSameDiskAndKeepsTheBytes() {
        val from = make(temp.newFolder("a"), "Game.iso", "disc")
        val to = File(temp.root, "b/Games/Game.iso")
        FolderMove.moveFile(from, to)
        assertFalse(from.exists())
        assertEquals("disc", to.readText())
    }

    @Test fun sameLooksAtTheBytesWhenTheDatesDiffer() {
        val a = make(temp.newFolder("x"), "f", "same", date = 1_000_000_000_000L)
        val b = make(temp.newFolder("y"), "f", "same", date = 1_500_000_000_000L)
        val c = make(temp.newFolder("z"), "f", "diff", date = 1_600_000_000_000L)
        assertTrue(FolderMove.same(a, b))
        assertFalse(FolderMove.same(b, c))
        // The same length and date are taken as a copy while copying; deleting looks at the bytes.
        val d = make(temp.newFolder("w"), "f", "diff", date = 1_500_000_000_000L)
        assertTrue(FolderMove.same(b, d))
        assertFalse(FolderMove.sameBytes(b, d))
        assertArrayEquals(a.readBytes(), b.readBytes())
    }
}
