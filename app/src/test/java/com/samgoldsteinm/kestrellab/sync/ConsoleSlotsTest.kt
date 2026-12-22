package com.samgoldsteinm.kestrellab.sync

import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleSlotsTest {
    private fun game(id: String, system: GameSystem) = Game(id, id, system, "file:///$id", fileName = "$id.iso")
    private fun print(file: File) = Blob(MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }, file.length())

    @Test fun theIphonesSlotNamesAreUnderstood() {
        assertTrue(ConsoleSlots.isSlot("psp/ULUS10041DATA", ConsoleSlots.KEY))
        assertTrue(ConsoleSlots.isSlot("vita/PCSE00000", ConsoleSlots.KEY))
        assertTrue(ConsoleSlots.isSlot("wii/00010000/52534245/data", ConsoleSlots.KEY))
        assertTrue(ConsoleSlots.isSlot("wiiu/00050000/10145c00", ConsoleSlots.KEY))
        assertTrue(ConsoleSlots.isSlot("gc-gci/USA/Card A/01-GALE-SuperSmash.gci", ConsoleSlots.KEY))
        assertTrue(ConsoleSlots.isSlot("game-ps2-card/Mcd001.ps2", "a game's key"))
        // A game's own card isn't the console's, nor the other way round; names that climb out are never slots.
        assertFalse(ConsoleSlots.isSlot("game-ps2-card/Mcd001.ps2", ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("psp/ULUS10041DATA", "a game's key"))
        assertFalse(ConsoleSlots.isSlot("psp/..", ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("psp/.hidden", ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("wii/00010000/52534245", ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("battery", ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("wii-miis/RFL_DB.dat", ConsoleSlots.KEY))
    }

    @Test fun titlesAreTheIphones() {
        assertEquals("PSP save · ULUS10041DATA", ConsoleSlots.title("psp/ULUS10041DATA"))
        assertEquals("Wii save · 52534245", ConsoleSlots.title("wii/00010000/52534245/data"))
        assertEquals("PSP save · ULUS10041DATA", Slots.title("psp/ULUS10041DATA"))
        assertEquals("Battery save", Slots.title("battery"))
    }

    @Test fun whereTheyGoHere() {
        assertEquals("PSP/SAVEDATA/ULUS10041DATA", ConsoleSlots.localPath("psp/ULUS10041DATA", ConsoleSlots.KEY))
        assertEquals("Cemu/save/10145c00", ConsoleSlots.localPath("wiiu/00050000/10145c00", ConsoleSlots.KEY))
        assertNull(ConsoleSlots.localPath("wiiu/0005000e/10145c00", ConsoleSlots.KEY))
        assertEquals("Mcd001.ps2", ConsoleSlots.localPath("game-ps2-card/Mcd001.ps2", "key"))
        assertNull(ConsoleSlots.localPath("game-ps2-card/Other.ps2", "key"))
        assertEquals("User/GC/USA/Card A/01-GALE.gci", ConsoleSlots.localPath("gc-gci/USA/Card A/01-GALE.gci", ConsoleSlots.KEY))
    }

    @Test fun versionsMustHoldWhatTheIphoneTakes() {
        val blob = Blob("a".repeat(64), 3)
        assertTrue(ConsoleSlots.valid("psp/X", ConsoleSlots.KEY, mapOf("PARAM.SFO" to blob, "sub/DATA.BIN" to blob)))
        assertFalse(ConsoleSlots.valid("psp/X", ConsoleSlots.KEY, emptyMap()))
        assertFalse(ConsoleSlots.valid("psp/X", ConsoleSlots.KEY, mapOf("../x" to blob)))
        assertTrue(ConsoleSlots.valid("game-ps2-card/Mcd001.ps2", "key", mapOf("save" to blob)))
        assertFalse(ConsoleSlots.valid("game-ps2-card/Mcd001.ps2", "key", mapOf("Mcd001.ps2" to blob)))
    }

    @Test fun savesAreFoundInEachGamesFolderAndTheNewestCounts() {
        val root = Files.createTempDirectory("slots").toFile()
        val one = game("one", GameSystem.Psp)
        val two = game("two", GameSystem.Psp)
        val cube = game("cube", GameSystem.GameCube)
        val card = game("card", GameSystem.Ps2)
        File(root, "Saves/one/PSP/SAVEDATA/ULUS1/DATA.BIN").apply { parentFile.mkdirs(); writeText("old"); setLastModified(1_000_000) }
        File(root, "Saves/two/PSP/SAVEDATA/ULUS1/DATA.BIN").apply { parentFile.mkdirs(); writeText("new"); setLastModified(2_000_000) }
        File(root, "Saves/two/PSP/SAVEDATA/.hidden/x").apply { parentFile.mkdirs(); writeText("x") }
        File(root, "Saves/cube/User/GC/USA/Card A/01-GALE.gci").apply { parentFile.mkdirs(); writeText("gci") }
        File(root, "Saves/card/Mcd001.ps2").apply { parentFile.mkdirs(); writeText("card") }
        File(root, "Saves/card/notes.txt").writeText("not a card")
        val spots = ConsoleSlots.spots(root, listOf(one, two, cube, card)) { if (it.id == "card") "cardkey" else null }.associateBy { it.key to it.slot }
        assertEquals(setOf(ConsoleSlots.KEY to "psp/ULUS1", ConsoleSlots.KEY to "gc-gci/USA/Card A/01-GALE.gci", "cardkey" to "game-ps2-card/Mcd001.ps2"), spots.keys)
        val psp = spots.getValue(ConsoleSlots.KEY to "psp/ULUS1")
        assertEquals(2, psp.places.size)
        assertEquals("two", ConsoleSlots.newest(psp)!!.game.id)
        assertEquals(setOf("DATA.BIN"), ConsoleSlots.files(ConsoleSlots.newest(psp)!!, psp.rule, ::print).keys)
        assertEquals(setOf("save"), ConsoleSlots.files(spots.getValue("cardkey" to "game-ps2-card/Mcd001.ps2").places.single(), rule("game-ps2-card"), ::print).keys)
        root.deleteRecursively()
    }

    @Test fun aSaveNoGameHasYetGoesToEveryGameOfItsConsoleAndIsSwappedInWhole() {
        val root = Files.createTempDirectory("slots").toFile()
        val games = listOf(game("one", GameSystem.Psp), game("two", GameSystem.Psp), game("nes", GameSystem.Nes))
        val targets = ConsoleSlots.targets(root, ConsoleSlots.KEY, "psp/NEW1", null, games, null)
        assertEquals(listOf("one", "two"), targets.map { it.game.id })
        val staged = Files.createTempDirectory("staged").toFile()
        val a = File(staged, "0").apply { writeText("param") }
        val b = File(staged, "1").apply { writeText("data") }
        File(root, "Saves/one/PSP/SAVEDATA/NEW1/OLD.BIN").apply { parentFile.mkdirs(); writeText("gone") }
        for (place in targets) ConsoleSlots.install(place, rule("psp"), mapOf("PARAM.SFO" to a, "sub/DATA.BIN" to b), 5_000_000)
        for (id in listOf("one", "two")) {
            val folder = File(root, "Saves/$id/PSP/SAVEDATA/NEW1")
            assertEquals("param", File(folder, "PARAM.SFO").readText())
            assertEquals("data", File(folder, "sub/DATA.BIN").readText())
            assertFalse(File(folder, "OLD.BIN").exists())
        }
        assertTrue(File(root, "Saves/one/PSP/SAVEDATA").list()!!.none { it.startsWith(".") })
        // A game's own card goes to that game only.
        val card = game("card", GameSystem.Ps2)
        val place = ConsoleSlots.targets(root, "key", "game-ps2-card/Mcd001.ps2", null, listOf(card, game("other", GameSystem.Ps2)), card).single()
        ConsoleSlots.install(place, rule("game-ps2-card"), mapOf("save" to a), 5_000_000)
        assertEquals("param", File(root, "Saves/card/Mcd001.ps2").readText())
        root.deleteRecursively()
        staged.deleteRecursively()
    }

    private fun rule(id: String) = ConsoleSlots.rules.first { it.id == id }
    private val ids = "0".repeat(32) + "/" + "0".repeat(32)

    @Test fun a3dsSaveGoesOnlyToItsOwnTitle() {
        val slot = "3ds/$ids/title/00040000/0011c400/data"
        assertTrue(ConsoleSlots.isSlot(slot, ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("3ds/$ids/title/0004008c/0011c400/data", ConsoleSlots.KEY))
        assertFalse(ConsoleSlots.isSlot("3ds/$ids/title/00040000/0011c400/content", ConsoleSlots.KEY))
        assertEquals("Nintendo 3DS save · 0011c400", ConsoleSlots.title(slot))
        val root = Files.createTempDirectory("slots").toFile()
        val games = listOf("ruby", "other", "unreadable").map { game(it, GameSystem.N3ds) } + game("psp", GameSystem.Psp)
        val titles = mapOf("ruby" to 0x000400000011C400L, "other" to 0x0004000000ABC100L)
        fun places(of: String) = ConsoleSlots.targets(root, ConsoleSlots.KEY, of, null, games, null, { titles[it.id] })
        val place = places(slot).single()
        assertEquals(File(root, "Saves/ruby/Azahar/sdmc/Nintendo 3DS/$ids/title/00040000/0011c400/data"), place.file)
        // Its update's save folder is the same game's; a title no game here has goes nowhere.
        assertEquals(listOf("ruby"), places("3ds/$ids/title/0004000e/0011c400/data").map { it.game.id })
        assertTrue(places("3ds/$ids/title/00040000/00999900/data").isEmpty())
        val main = Files.createTempFile("staged", "").toFile().apply { writeText("progress") }
        ConsoleSlots.install(place, rule("3ds"), mapOf("00000001/main" to main), 5_000_000)
        val spot = ConsoleSlots.spots(root, games) { null }.single()
        assertEquals(slot, spot.slot)
        assertEquals(setOf("00000001/main"), ConsoleSlots.files(spot.places.single(), spot.rule, ::print).keys)
        // Once a game has it, that copy is the one kept up to date.
        assertEquals(listOf("ruby"), ConsoleSlots.targets(root, ConsoleSlots.KEY, slot, spot, games, null).map { it.game.id })
        root.deleteRecursively()
        main.delete()
    }

    @Test fun extraDataGoesToTheGamesThatUseItAndKeepsWhatIsBesideIt() {
        val slot = "3ds-extdata/$ids/extdata/00000000/000011c5"
        assertTrue(ConsoleSlots.isSlot(slot, ConsoleSlots.KEY) && ConsoleSlots.isExtdata(slot))
        assertFalse(ConsoleSlots.isExtdata("3ds/$ids/title/00040000/0011c400/data"))
        val root = Files.createTempDirectory("slots").toFile()
        val games = listOf("ruby", "other", "none", "unknown").map { game(it, GameSystem.N3ds) }
        val uses = mapOf("ruby" to 0x11C5L, "other" to 0x22L, "none" to 0L)
        val targets = ConsoleSlots.targets(root, ConsoleSlots.KEY, slot, null, games, null, extdataOf = { uses[it.id] })
        assertEquals(listOf("ruby", "unknown"), targets.map { it.game.id })
        val place = targets.first()
        File(place.file, "user/old").apply { parentFile.mkdirs(); writeText("old") }
        File(place.file, "lock").writeText("the emulator's")
        val staged = Files.createTempFile("staged", "").toFile().apply { writeText("new") }
        ConsoleSlots.install(place, rule("3ds-extdata"), mapOf("metadata" to staged, "user/data" to staged), 5_000_000)
        assertEquals(setOf("metadata", "user/data"), ConsoleSlots.files(place, rule("3ds-extdata"), ::print).keys)
        assertEquals("the emulator's", File(place.file, "lock").readText())
        assertTrue(File(place.file, "boss").isDirectory && !File(place.file, "user/old").exists())
        val blob = print(staged)
        assertTrue(ConsoleSlots.valid(slot, ConsoleSlots.KEY, mapOf("icon" to blob, "boss/x" to blob)))
        assertFalse(ConsoleSlots.valid(slot, ConsoleSlots.KEY, mapOf("lock" to blob)))
        root.deleteRecursively()
        staged.delete()
    }

    @Test fun filesAreNamedAsTheIphoneNamesThem() {
        val name = Layout.slotFile(null, "Pixel", 0, "b".repeat(64), "psp/ULUS1", "sub/DATA.BIN")
        assertTrue(name, name.startsWith("Saves/Console storage/PSP save · ULUS1 · DATA - Pixel - "))
        assertTrue(name, name.endsWith(" [${"b".repeat(64)}].BIN"))
        assertEquals("b".repeat(64), Layout.hashIn(name))
        val card = Layout.slotFile(SharedGame("Sync Card", "ps2", "x.iso", emptyMap(), null), "Pixel", 0, "c".repeat(64), "game-ps2-card/Mcd001.ps2", "save")
        assertTrue(card, "/Sync Card/PS2 memory card · Mcd001.ps2 - Pixel - " in card && card.endsWith("]"))
    }
}
