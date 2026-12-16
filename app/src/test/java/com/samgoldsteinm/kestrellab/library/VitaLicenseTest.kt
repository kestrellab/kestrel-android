package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.Deflater

/** Vita licenses with data the tests make: a made-up content ID, a license of zeros and counting bytes, a PARAM.SFO. */
class VitaLicenseTest {
    private val titleId = "PCSE99999"
    private val contentId = "UP9999-PCSE99999_00-KESTRELTESTGAME0"

    private fun license(id: String = contentId) = ByteArray(512) { (it * 7).toByte() }.also { bytes ->
        bytes.fill(0, 0x10, 0x40)
        id.toByteArray().copyInto(bytes, 0x10)
    }

    /** A zRIF code as the format makes one: zlib with the pkg2zip dictionary, then base64. */
    private fun zrif(data: ByteArray): String {
        val deflater = Deflater(9)
        deflater.setDictionary(VitaLicense.dictionary)
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        deflater.end()
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private fun problem(block: () -> Unit): String = try { block(); fail("no problem"); "" } catch (e: VitaLicense.Problem) { e.message!! }

    @Test fun contentIds() {
        assertTrue(VitaLicense.matchesContentId(contentId, titleId))
        assertFalse(VitaLicense.matchesContentId(contentId, "PCSE00000"))
        assertFalse(VitaLicense.matchesContentId(contentId.lowercase(), titleId.lowercase()))
    }

    @Test fun zrifRoundTrip() {
        val data = license()
        assertArrayEquals(data, VitaLicense.decode(zrif(data)))
        // Whitespace from a pasted line is fine.
        assertArrayEquals(data, VitaLicense.decode(" " + zrif(data).chunked(20).joinToString("\n") + " "))
    }

    @Test fun badCodes() {
        val message = "This text could not be read as a Vita zRIF license."
        assertEquals(message, problem { VitaLicense.decode("not base64 at all!") })
        assertEquals(message, problem { VitaLicense.decode(zrif(ByteArray(100))) })
        assertEquals(message, problem { VitaLicense.decode("") })
    }

    @Test fun checks() {
        VitaLicense.check(license(), contentId)
        assertEquals("This license belongs to another game or edition.", problem { VitaLicense.check(license("UP9999-PCSE99999_00-KESTRELOTHERGAME"), contentId) })
        assertEquals("Choose a 512-byte Vita .rif or work.bin license file.", problem { VitaLicense.check(ByteArray(511), contentId) })
        assertEquals("Choose a 512-byte Vita .rif or work.bin license file.", problem { VitaLicense.check(license("SHORT"), contentId) })
    }

    /** A PARAM.SFO with UTF-8 fields only. */
    private fun sfo(fields: List<Pair<String, String>>): ByteArray {
        val keys = ByteArrayOutputStream()
        val values = ByteArrayOutputStream()
        val table = ByteBuffer.allocate(16 * fields.size).order(ByteOrder.LITTLE_ENDIAN)
        for ((name, value) in fields) {
            val bytes = value.toByteArray() + 0
            table.putShort(keys.size().toShort()).putShort(0x0204).putInt(bytes.size).putInt(bytes.size).putInt(values.size())
            keys.write(name.toByteArray() + 0)
            values.write(bytes)
        }
        val keysAt = 20 + table.capacity()
        val valuesAt = keysAt + keys.size()
        val head = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        head.put(byteArrayOf(0, 'P'.code.toByte(), 'S'.code.toByte(), 'F'.code.toByte())).putInt(0x101).putInt(keysAt).putInt(valuesAt).putInt(fields.size)
        return head.array() + table.array() + keys.toByteArray() + values.toByteArray()
    }

    @Test fun paramSfo() {
        val game = sfo(listOf("CATEGORY" to "gd", "CONTENT_ID" to contentId, "TITLE" to " Kestrel Test ", "TITLE_ID" to titleId))
        assertEquals(VitaLicense.Identity("Kestrel Test", titleId, contentId), VitaLicense.parseSfo(game))
        val homebrew = sfo(listOf("CATEGORY" to "gd", "TITLE" to "Homebrew", "TITLE_ID" to "KSTR00001"))
        assertEquals(VitaLicense.Identity("Homebrew", "KSTR00001", null), VitaLicense.parseSfo(homebrew))
        assertNull(VitaLicense.parseSfo(sfo(listOf("CATEGORY" to "gp", "TITLE" to "Patch", "TITLE_ID" to titleId))))
        assertNull(VitaLicense.parseSfo(ByteArray(40)))
    }
}
