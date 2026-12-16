package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** The Wii U's updates and DLC, read from metadata these tests make: a .wua's footer and folders, app.xml, title.tmd. */
class WiiUContentTest {
    private val game = 0x0005000010101A00L
    private val update = 0x0005000E10101A00L
    private val dlc = 0x0005000C10101A00L

    /** A .wua with only what is read: the names, the root folder and one folder per title, and the footer. */
    private fun wua(folders: List<String>): ByteArray {
        val names = ByteArrayOutputStream()
        val offsets = folders.map { name ->
            val at = names.size()
            names.write(name.length)
            names.write(name.toByteArray())
            at
        }
        val tree = ByteBuffer.allocate(16 * (1 + folders.size))
        tree.putInt(0).putInt(1).putInt(folders.size).putInt(0) // root: a folder, its children start at entry 1
        offsets.forEach { tree.putInt(it).putInt(0).putInt(0).putInt(0) }
        val body = ByteArrayOutputStream()
        body.write(ByteArray(64)) // stands in for the compressed data
        val namesAt = body.size().toLong(); body.write(names.toByteArray())
        val treeAt = body.size().toLong(); body.write(tree.array())
        val footerSize = 16 * 6 + 32 + 8 + 4 + 4
        val total = body.size() + footerSize.toLong()
        val footer = ByteBuffer.allocate(footerSize)
        footer.putLong(0).putLong(0) // compressed data
        footer.putLong(0).putLong(0) // offset records
        footer.putLong(namesAt).putLong(names.size().toLong())
        footer.putLong(treeAt).putLong(tree.capacity().toLong())
        footer.putLong(0).putLong(0).putLong(0).putLong(0)
        footer.put(ByteArray(32)).putLong(total).putInt(1).putInt(0x169F52D6)
        body.write(footer.array())
        return body.toByteArray()
    }

    private fun titles(bytes: ByteArray) = WiiUContent.wuaTitles(bytes.size.toLong()) { at, count ->
        if (at < 0 || at + count > bytes.size) null else bytes.copyOfRange(at.toInt(), at.toInt() + count)
    }

    @Test fun wuaTitlesAreItsRootFolders() {
        val bytes = wua(listOf("%016x_v0".format(game), "%016x_v48".format(update), "notatitle"))
        assertEquals(listOf(game to 0, update to 48), titles(bytes))
    }

    @Test fun aWuaCutShortIsNotRead() {
        val bytes = wua(listOf("%016x_v32".format(update)))
        assertNull(titles(bytes.copyOf(bytes.size - 1)))
        assertNull(titles(ByteArray(300)))
    }

    @Test fun kindsAndBases() {
        assertEquals(WiiUContent.Kind.Update(game), WiiUContent.kind(update))
        assertEquals(WiiUContent.Kind.Dlc(game), WiiUContent.kind(dlc))
        assertEquals(WiiUContent.Kind.Game, WiiUContent.kind(game))
        assertEquals(game, WiiUContent.baseTitleId(update))
    }

    @Test fun appXmlAndTmd() {
        val xml = "<?xml version=\"1.0\"?><app><title_id type=\"hexBinary\" length=\"8\">0005000E10101A00</title_id>" +
            "<title_version type=\"hexBinary\" length=\"2\">0030</title_version></app>"
        assertEquals(update, WiiUContent.xmlTitleId(xml))
        assertEquals(48, WiiUContent.xmlVersion(xml))
        val tmd = ByteArray(0x200).also { ByteBuffer.wrap(it).putLong(0x18C, dlc) }
        assertEquals(dlc, WiiUContent.tmdTitleId(tmd))
        assertNull(WiiUContent.tmdTitleId(ByteArray(0x200)))
    }

    private fun problem(block: () -> Unit): String = try { block(); fail("no problem"); "" } catch (e: AddOnProblem) { e.message!! }

    @Test fun checkSaysWhatIsWrong() {
        assertEquals(update, WiiUContent.check(listOf(update), AddOnSlot.Update, game))
        assertEquals("This is a game, not an update. Add it with Add games.", problem { WiiUContent.check(listOf(game, update), AddOnSlot.Update, game) })
        assertEquals("This is an update, not DLC. Use Add update instead.", problem { WiiUContent.check(listOf(update), AddOnSlot.Dlc, game) })
        assertEquals("This DLC is for a different game.", problem { WiiUContent.check(listOf(0x0005000C20202B00L), AddOnSlot.Dlc, game) })
        assertTrue(problem { WiiUContent.check(emptyList(), AddOnSlot.Dlc, game) }.startsWith("Kestrel Lab couldn’t read"))
    }

    @Test fun installedReadsItsFolder() {
        val root = kotlin.io.path.createTempDirectory("wiiu-addons").toFile()
        try {
            val folder = java.io.File(root, "%016x".format(game)).apply { mkdirs() }
            java.io.File(folder, "%016x.wua".format(update)).writeBytes(wua(listOf("%016x_v48".format(update))))
            java.io.File(folder, "%016x/code".format(dlc)).apply { mkdirs() }.resolve("app.xml")
                .writeText("<app><title_version>0010</title_version></app>")
            java.io.File(folder, ".adding").mkdirs()
            val items = WiiUContent.installed(game, root)
            assertEquals(listOf(update to 48, dlc to 16), items.map { it.titleId to it.version })
            assertEquals(listOf(AddOnSlot.Update, AddOnSlot.Dlc), items.map { it.slot })
            WiiUContent.remove(AddOnSlot.Update, game, root)
            assertEquals(listOf(dlc), WiiUContent.installed(game, root).map { it.titleId })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun threeDsCheckSaysWhatIsWrong() {
        val base = 0x0004000000ABC100L
        N3dsAddOns.check("u.cia", 0x0004000E00ABC100L, AddOnSlot.Update, base)
        assertEquals("Pick a .cia file: 3DS updates and DLC come as .cia packages.", problem { N3dsAddOns.check("u.3ds", 1, AddOnSlot.Update, base) })
        assertEquals("This is DLC, not an update. Use Add DLC instead.", problem { N3dsAddOns.check("d.cia", 0x0004008C00ABC100L, AddOnSlot.Update, base) })
        assertEquals("This update is for a different game.", problem { N3dsAddOns.check("u.cia", 0x0004000E00ABC200L, AddOnSlot.Update, base) })
        assertEquals("This is a game, not DLC. Add it with Add games.", problem { N3dsAddOns.check("g.cia", base, AddOnSlot.Dlc, base) })
        assertEquals("1 DLC", AddOns(base, null, listOf(AddOns.Item("DLC"))).summary)
        assertEquals("None", AddOns(base).summary)
    }
}
