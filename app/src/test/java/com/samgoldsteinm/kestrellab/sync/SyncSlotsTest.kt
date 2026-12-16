package com.samgoldsteinm.kestrellab.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Save slots, versions and the formats the iPhone and the PC read: everything here is made by the tests. */
class SyncSlotsTest {
    private val phone = "6F9619FF-8B86-D011-B42D-00C04FC964FF"
    private val android = "0A1B2C3D-0000-4000-8000-000000000001"
    private fun blob(text: String) = Blob(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).hex(), text.length.toLong())
    private fun version(id: String, writer: String, clock: Map<String, Long>, files: Map<String, Blob>) = Revision(id, writer, writer.take(4), clock, 787_654_321.5, files)

    @Test fun stateSlotsAreNamedAsOnTheIphone() {
        assertTrue(Slots.isState("manual-0"))
        assertTrue(Slots.isState("manual-12"))
        assertTrue(Slots.isState("auto-0"))
        assertFalse("leading zero", Slots.isState("manual-01"))
        assertFalse(Slots.isState("manual--1"))
        assertFalse(Slots.isState("manual"))
        assertFalse(Slots.isState("quick-1"))
        assertFalse(Slots.isState("battery"))
        assertEquals("Battery save", Slots.title("battery"))
        assertEquals("Save slot 3", Slots.title("manual-3"))
        assertEquals("Auto save 0", Slots.title("auto-0"))
        assertEquals("game", Slots.seen("game", "battery"))
        assertEquals("game/manual-2", Slots.seen("game", "manual-2"))
    }

    @Test fun onlyFilesTheIphoneAcceptsGoInAVersion() {
        val state = blob("state")
        assertTrue(Slots.valid("battery", mapOf("sav" to blob("save"))))
        assertTrue("deleted", Slots.valid("battery", emptyMap()))
        assertFalse(Slots.valid("battery", mapOf("state" to state)))
        assertTrue(Slots.valid("manual-1", mapOf("state" to state)))
        assertTrue(Slots.valid("manual-1", mapOf("state" to state, "png" to blob("png"))))
        assertTrue("deleted", Slots.valid("auto-3", emptyMap()))
        assertFalse("a picture alone", Slots.valid("manual-1", mapOf("png" to blob("png"))))
        assertFalse("an empty state", Slots.valid("manual-1", mapOf("state" to Blob(state.hash, 0))))
        assertFalse(Slots.valid("manual-1", mapOf("state" to state, "core" to blob("core"))))
        assertFalse(Slots.valid("wii/save", mapOf("save" to state)))
    }

    @Test fun aVersionThatSawAnotherReplacesIt() {
        val first = version("A", phone, mapOf(phone to 1), mapOf("state" to blob("one")))
        val second = version("B", android, mapOf(phone to 1, android to 1), mapOf("state" to blob("two")))
        assertEquals(listOf("B"), Slots.heads(listOf(first, second)).map { it.id })
        // The same version listed by two devices is one.
        assertEquals(listOf("B"), Slots.heads(listOf(second, first, second)).map { it.id })
    }

    @Test fun versionsMadeApartAreBothKeptForThePlayer() {
        val base = version("A", phone, mapOf(phone to 1), mapOf("sav" to blob("one")))
        val there = version("B", phone, mapOf(phone to 2), mapOf("sav" to blob("two")))
        val here = version("C", android, mapOf(phone to 1, android to 1), mapOf("sav" to blob("three")))
        assertEquals(listOf("B", "C"), Slots.heads(listOf(base, there, here)).map { it.id })
        // The player's choice is a new version that saw both.
        val chosen = Slots.next(android, listOf(there, here), here)
        assertEquals(mapOf(phone to 2L, android to 2L), chosen)
        val made = version("D", android, chosen, there.files)
        assertEquals(listOf("D"), Slots.heads(listOf(base, there, here, made)).map { it.id })
    }

    @Test fun aNewVersionCountsPastTheLastOneThisDevicePublished() {
        val listed = version("A", android, mapOf(android to 5), mapOf("sav" to blob("x")))
        // Built on an older version of the phone's, but this device's count still goes up from 5.
        val older = version("B", phone, mapOf(phone to 3, android to 2), mapOf("sav" to blob("y")))
        assertEquals(mapOf(phone to 3L, android to 6L), Slots.next(android, listOf(older), listed))
        assertEquals(mapOf(android to 1L), Slots.next(android, emptyList(), null))
    }

    @Test fun heldSavesMoveToTheListUnlessItHasANewerOne() {
        val listedOld = version("A", android, mapOf(android to 1), mapOf("sav" to blob("a")))
        val heldNew = version("B", android, mapOf(android to 2), mapOf("sav" to blob("b")))
        val heldState = version("C", android, mapOf(android to 1), mapOf("state" to blob("c")))
        val listedNewer = version("D", android, mapOf(android to 3), mapOf("state" to blob("d")))
        val settled = Slots.settle(mapOf("battery" to listedOld, "manual-0" to listedNewer), mapOf("battery" to heldNew, "manual-0" to heldState))
        assertEquals("B", settled.getValue("battery").id)
        assertEquals("the list's is newer", "D", settled.getValue("manual-0").id)
        assertEquals(mapOf("auto-0" to heldState), Slots.settle(null, mapOf("auto-0" to heldState)))
    }

    @Test fun stateVersionsGoInTheListAsTheIphoneWritesThem() {
        val game = SharedGame("Test Game", "snes", "Test Game.sfc", mapOf("Test Game.sfc" to blob("rom")), null)
        val catalog = Catalog(android, 4)
        catalog.games[game.key] = game
        val state = version("11111111-2222-3333-4444-555555555555", android, mapOf(android to 2, phone to 1), mapOf("state" to blob("s"), "png" to blob("p")))
        catalog.saves[game.key] = sortedMapOf("battery" to version("A", android, mapOf(android to 1), mapOf("sav" to blob("b"))), "manual-0" to state)
        val text = catalog.json()
        // A clock is a list of devices and counts, sorted, as Swift writes a dictionary keyed by UUID.
        assertTrue(text, text.contains("\"clock\":[\"$android\",2,\"$phone\",1]"))
        assertTrue(text.contains("\"format\":2"))
        val back = Catalog.read(text)
        assertEquals(state, back.saves.getValue(game.key).getValue("manual-0"))
        assertEquals(setOf("battery", "manual-0"), back.saves.getValue(game.key).keys)
        // A clock written as an object is read too.
        val objectClock = text.replace("\"clock\":[\"$android\",2,\"$phone\",1]", "\"clock\":{\"$android\":2,\"$phone\":1}")
        assertEquals(state.clock, Catalog.read(objectClock).saves.getValue(game.key).getValue("manual-0").clock)
    }

    @Test fun aOneFileGamesKeyIsItsConsoleAndHash() {
        val rom = blob("rom")
        val key = SharedGame("Any name", "gba", "x.gba", mapOf("x.gba" to rom), null).key
        val expected = MessageDigest.getInstance("SHA-256").digest(("gba\u0000" + rom.hash + "\u0000").toByteArray()).hex()
        assertEquals(expected, key)
        assertEquals("another name and file name, the same game", key, SharedGame("Other", "gba", "y.gba", mapOf("y.gba" to rom), null).key)
    }

    // ---- Apple's LZ4, as the iPhone keeps big states -------------------------------------------------------------------

    private fun le(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())

    /** An LZ4 block of only literals. */
    private fun literals(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val n = bytes.size
        if (n < 15) out.write(n shl 4) else {
            out.write(0xF0)
            var left = n - 15
            while (left >= 255) { out.write(255); left -= 255 }
            out.write(left)
        }
        out.write(bytes)
        return out.toByteArray()
    }

    private fun unpack(stream: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        AppleLz4.unpack(ByteArrayInputStream(stream), out)
        return out.toByteArray()
    }

    @Test fun anLz4BlockWithAMatchThatOverlapsItself() {
        // "ab", then a match 2 back of 10 bytes: "ababababab", then "!" as the last literals.
        val packed = byteArrayOf((2 shl 4 or 6).toByte(), 'a'.code.toByte(), 'b'.code.toByte(), 2, 0, (1 shl 4).toByte(), '!'.code.toByte())
        val out = ByteArray(13)
        assertEquals(13, AppleLz4.block(packed, out, 0))
        assertEquals("ababababab" + "ab!", String(out))
    }

    @Test fun appleStreamsOfPackedAndPlainBlocks() {
        val first = ByteArray(300) { (it % 7).toByte() }
        val second = "plain bytes".toByteArray()
        val block = literals(first)
        // The third block copies from the first: 4 bytes from 311 back.
        val third = byteArrayOf(0x00, (311 and 255).toByte(), (311 shr 8).toByte())
        val stream = "bv41".toByteArray() + le(first.size) + le(block.size) + block +
            "bv4-".toByteArray() + le(second.size) + second +
            "bv41".toByteArray() + le(4) + le(third.size) + third +
            "bv4$".toByteArray()
        assertArrayEquals(first + second + first.copyOfRange(0, 4), unpack(stream))
        assertTrue(AppleLz4.isPacked("TXL4bv41".toByteArray()))
        assertFalse(AppleLz4.isPacked("RASTATE".toByteArray()))
    }

    @Test(expected = java.io.IOException::class)
    fun aDamagedStreamStops() {
        unpack("bv41".toByteArray() + le(10) + le(3) + byteArrayOf(0x00, 0x00, 0x00) + "bv4$".toByteArray())
    }

    @Test fun pcAddressesKeepOnlyUnreservedCharacters() {
        assertEquals("Saves%2FSNES%2FA%20Game%20%5Babc%5D.sav", PcSync.encode("Saves/SNES/A Game [abc].sav"))
        assertEquals("Pok%C3%A9mon-1._~", PcSync.encode("Pokémon-1._~"))
    }

    @Test fun aSliceReadsOnlyItsShareAndCountsIt() {
        var counted = 0
        val slice = Slice(ByteArrayInputStream(ByteArray(100) { it.toByte() }), 40) { _, _, n -> counted += n }
        assertEquals(40, slice.readBytes().size)
        assertEquals(40, counted)
    }
}
