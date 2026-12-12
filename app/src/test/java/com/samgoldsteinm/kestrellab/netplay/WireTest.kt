package com.samgoldsteinm.kestrellab.netplay

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {
    private fun bytes(hex: String) = hex.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun endpoints() {
        assertEquals("192.168.1.20:5678", Endpoint.parse("192.168.1.20:5678").toString())
        for (bad in listOf("", "1.2.3.4", "1.2.3:5", "1.2.3.256:5", "[::1]:5", "example.com:80", "1.2.3.4:70000", "1.2.3.4:0")) assertNull(bad, Endpoint.parse(bad))
        for (home in listOf("10.0.0.1", "172.16.0.1", "172.31.9.9", "192.168.0.1", "169.254.1.1", "100.64.0.1", "127.0.0.1")) assertFalse(home, Endpoint.parse("$home:1")!!.isPublic)
        for (far in listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "203.0.113.1")) assertTrue(far, Endpoint.parse("$far:1")!!.isPublic)
    }

    /** The address in RFC 5769's own examples. */
    @Test fun xorAddress() {
        val address = Endpoint.parse("192.0.2.1:32853")!!
        assertArrayEquals(bytes("0001 a147 e112a643"), Stun.xor(address))
        assertEquals(address, Stun.readXor(bytes("0001 a147 e112a643")))
        assertNull(Stun.readXor(bytes("0002 a147 e112a643")))
    }

    @Test fun stunMessages() {
        val message = Stun.Builder(Stun.ALLOCATE, ByteArray(12) { it.toByte() }).add(Stun.NONCE, "abcde").build()
        assertArrayEquals(bytes("0003 000c 2112a442 000102030405060708090a0b 0015 0005 6162636465 000000"), message)
        assertTrue(Stun.isStun(message))
        assertFalse(Stun.isStun(bytes("c5 01 00 00000000")))
        assertEquals("abcde", Stun.attributes(message)[Stun.NONCE]!!.decodeToString())
        // Cut off anywhere, it must still be read without failing.
        for (length in 20 until message.size) Stun.attributes(message.copyOf(length))
    }

    /** RFC 2202's test for HMAC-SHA1, and TURN's key as MD5("user:realm:pass") from RFC 5389, 15.4. */
    @Test fun signing() {
        assertEquals("effcdf6ae5eb2fa2d27416d5f184df9c259a7c79", Stun.sign("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray()).hex())
        assertEquals("8493fbc53ba582fb4c044c456bdc40eb", Stun.key("user", "realm", "pass").hex())
    }

    /** RFC 6455's own example. */
    @Test fun webSocketKey() = assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", LobbyClient.accept("dGhlIHNhbXBsZSBub25jZQ=="))

    @Test fun zlib() {
        val data = ByteArray(300_000) { (it / 7 % 200).toByte() }
        val packed = zip(data)
        assertEquals(0x78, packed[0].toInt())
        assertArrayEquals(data, unzip(packed, data.size))
        assertNull(unzip(packed, data.size - 1))
        assertNull(unzip(packed, data.size + 1))
        assertNull(unzip(packed.copyOf(packed.size / 2), data.size))
        assertNull(unzip(packed.also { it[packed.size - 1] = (it[packed.size - 1] + 1).toByte() }, data.size))
        // What another zlib makes of "kestrel", level 9 header and all.
        assertEquals("kestrel", unzip(bytes("78dacb4e2d2e294acd01000bed02fb"), 7)?.decodeToString())
    }

    @Test fun games() {
        val game = GameDescription("A \"game\"", "gba", null, "crc:cbf43926:9", 9, "mgba_libretro", mapOf("a" to "1", "b" to "ON"))
        val json = Json.parseToJsonElement(game.json().toString()).jsonObject
        assertEquals(JsonNull, json["sha256"])
        assertEquals(game, GameDescription.from(json))
        // Numbers where text is expected, and things it doesn't know.
        val odd = GameDescription.from(Json.parseToJsonElement("""{"system":"gba","size":9.0,"options":{"n":3,"x":null},"new":[1]}""").jsonObject)
        assertEquals(mapOf("n" to "3"), odd.options)
        assertFalse(odd.sameGame(game))
        assertTrue(game.sameGame(game.copy(title = "Another name", sha256 = "ab")))
        assertFalse(game.sameGame(game.copy(contentKey = "crc:00000000:9")))
        assertFalse(game.sameGame(game.copy(system = "gb")))
        assertTrue(game.sameCore(game.copy(core = "MGBA_libretro")))
    }

    @Test fun fingerprints() {
        val file = "123456789".toByteArray()
        val small = GameDescription.identify(9) { file.inputStream() }
        assertEquals("crc:cbf43926:9", small.contentKey)
        assertEquals("15e2b0d3c33891ebb0f1ef609ec419420c20e320ce94c65fbc8c3312448eb225", small.sha256)
        assertEquals(small.contentKey, GameDescription.contentKey(0xCBF43926, 9))
        assertNotNull(small.sha256)
    }
}
