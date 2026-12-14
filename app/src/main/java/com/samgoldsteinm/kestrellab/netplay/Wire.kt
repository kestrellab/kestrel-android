package com.samgoldsteinm.kestrellab.netplay

import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// The bytes of online play (docs/netplay.md). All of it must stay what Kestrel Lab on the iPhone and Windows sends and reads.

/** An IPv4 address and port, written "1.2.3.4:5678". `address` holds 1.2.3.4 as 0x01020304. */
internal data class Endpoint(val address: Int, val port: Int) {
    val socketAddress: InetSocketAddress by lazy {
        InetSocketAddress(InetAddress.getByAddress(ByteArray(4) { octet(it).toByte() }), port)
    }

    private fun octet(index: Int) = address ushr (24 - 8 * index) and 0xFF

    /** On the internet: not a home network, this device, link-local or a carrier's shared range. */
    val isPublic: Boolean
        get() {
            val a = octet(0)
            val b = octet(1)
            return !(a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || (a == 100 && b in 64..127))
        }

    override fun toString() = "${octet(0)}.${octet(1)}.${octet(2)}.${octet(3)}:$port"

    companion object {
        fun of(address: InetAddress, port: Int): Endpoint? =
            if (address is Inet4Address) Endpoint(ByteBuffer.wrap(address.address).int, port) else null

        /** Null for anything that isn't an IPv4 address and port: names are never looked up. */
        fun parse(text: String): Endpoint? {
            val colon = text.lastIndexOf(':')
            if (colon < 0) return null
            val port = text.substring(colon + 1).toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val parts = text.substring(0, colon).trim().split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
            if (parts.size != 4) return null
            return Endpoint(parts.fold(0) { all, part -> all shl 8 or part }, port)
        }
    }
}

/** Little-endian, as every number in Kestrel's own packets is. */
internal fun ByteArray.little(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

/** STUN (RFC 5389) and TURN (RFC 5766) messages: this device's internet address, and a relay when nothing direct gets through. */
internal object Stun {
    const val MAGIC = 0x2112A442
    const val BINDING = 0x0001
    const val ALLOCATE = 0x0003
    const val REFRESH = 0x0004
    const val PERMIT = 0x0008
    const val SEND = 0x0016
    const val DATA = 0x0017
    const val SUCCESS = 0x0100

    const val MAPPED = 0x0001
    const val USERNAME = 0x0006
    const val INTEGRITY = 0x0008
    const val ERROR = 0x0009
    const val LIFETIME = 0x000D
    const val PEER = 0x0012
    const val PAYLOAD = 0x0013
    const val REALM = 0x0014
    const val NONCE = 0x0015
    const val RELAYED = 0x0016
    const val TRANSPORT = 0x0019
    const val XOR_MAPPED = 0x0020

    val UDP = byteArrayOf(17, 0, 0, 0)

    private val random = SecureRandom()

    fun lifetime(seconds: Int): ByteArray = ByteBuffer.allocate(4).putInt(seconds).array()

    /** The first two bits are 0 and the magic cookie is at 4. Kestrel's own packets start with C5. */
    fun isStun(data: ByteArray) = data.size >= 20 && data[0].toInt() and 0xC0 == 0 && ByteBuffer.wrap(data).getInt(4) == MAGIC

    fun type(data: ByteArray) = ByteBuffer.wrap(data).getShort(0).toInt() and 0xFFFF
    fun transaction(data: ByteArray) = data.copyOfRange(8, 20).hex()

    class Builder(type: Int, val id: ByteArray = ByteArray(12).also(random::nextBytes)) {
        private val body = ByteArrayOutputStream()
        private val type = type

        fun add(attribute: Int, value: ByteArray) = apply {
            body.write(ByteBuffer.allocate(4).putShort(attribute.toShort()).putShort(value.size.toShort()).array())
            body.write(value)
            repeat((4 - value.size % 4) % 4) { body.write(0) }
        }

        fun add(attribute: Int, value: String) = add(attribute, value.toByteArray())
        fun add(attribute: Int, value: Endpoint) = add(attribute, xor(value))

        /** With a key, signed with it last (MESSAGE-INTEGRITY), over a length that already counts the signature. */
        fun build(key: ByteArray? = null): ByteArray {
            if (key != null) add(INTEGRITY, sign(key, message(body.size() + 24)))
            return message(body.size())
        }

        private fun message(length: Int): ByteArray = ByteBuffer.allocate(20 + body.size())
            .putShort(type.toShort()).putShort(length.toShort()).putInt(MAGIC).put(id).put(body.toByteArray()).array()
    }

    fun sign(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA1").run { init(SecretKeySpec(key, "HmacSHA1")); doFinal(data) }

    /** TURN's long-term key. */
    fun key(user: String, realm: String, password: String): ByteArray =
        MessageDigest.getInstance("MD5").digest("$user:$realm:$password".toByteArray())

    /** A message's attributes by type, the first of each. */
    fun attributes(data: ByteArray): Map<Int, ByteArray> {
        val found = HashMap<Int, ByteArray>()
        val buffer = ByteBuffer.wrap(data)
        val end = minOf((buffer.getShort(2).toInt() and 0xFFFF) + 20, data.size)
        var at = 20
        while (at + 4 <= end) {
            val type = buffer.getShort(at).toInt() and 0xFFFF
            val size = buffer.getShort(at + 2).toInt() and 0xFFFF
            if (at + 4 + size > end) break
            found.putIfAbsent(type, data.copyOfRange(at + 4, at + 4 + size))
            at += 4 + (size + 3) / 4 * 4
        }
        return found
    }

    fun error(attributes: Map<Int, ByteArray>): Int = attributes[ERROR]?.takeIf { it.size >= 4 }?.let { it[2] * 100 + it[3] } ?: 0

    fun xor(endpoint: Endpoint): ByteArray = ByteBuffer.allocate(8)
        .putShort(1).putShort((endpoint.port xor (MAGIC ushr 16)).toShort()).putInt(endpoint.address xor MAGIC).array()

    fun readXor(value: ByteArray?): Endpoint? =
        readPlain(value)?.let { Endpoint(it.address xor MAGIC, it.port xor (MAGIC ushr 16)) }

    fun readPlain(value: ByteArray?): Endpoint? {
        if (value == null || value.size < 8 || value[1].toInt() != 1) return null
        val buffer = ByteBuffer.wrap(value)
        return Endpoint(buffer.getInt(4), buffer.getShort(2).toInt() and 0xFFFF)
    }
}

/** One zlib stream, header included. */
internal fun zip(data: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.BEST_SPEED)
    try {
        deflater.setInput(data)
        deflater.finish()
        val out = ByteArrayOutputStream(data.size / 4 + 64)
        val buffer = ByteArray(64 * 1024)
        while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
        return out.toByteArray()
    } finally { deflater.end() }
}

/** The bytes a zlib stream holds, or null when they aren't exactly `length` long. */
internal fun unzip(data: ByteArray, length: Int): ByteArray? {
    val inflater = Inflater()
    try {
        inflater.setInput(data)
        val out = ByteArray(length)
        var at = 0
        while (at < length) {
            val read = inflater.inflate(out, at, length - at)
            if (read <= 0) return null
            at += read
        }
        // The end of the stream, where its checksum is compared, may still be unread.
        return if (inflater.inflate(ByteArray(1)) == 0 && inflater.finished()) out else null
    } catch (_: java.util.zip.DataFormatException) {
        return null
    } finally { inflater.end() }
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/**
 * A large console's save package (docs/online-cores.md, section 4): for each file, a name length (byte), the name (UTF-8),
 * its size (uint32, little-endian), its bytes. "battery" is the core's save memory; the rest are files of its save folder.
 */
internal fun pack(files: Map<String, ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    for ((name, data) in files) {
        val label = name.toByteArray()
        require(label.size in 1..255)
        out.write(label.size)
        out.write(label)
        out.write(ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(data.size).array())
        out.write(data)
    }
    return out.toByteArray()
}

/** The files of a save package, or null when it isn't one: a name with a slash, a backslash or "..", or cut short. */
internal fun unpack(data: ByteArray): Map<String, ByteArray>? {
    val files = LinkedHashMap<String, ByteArray>()
    val body = ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    while (body.hasRemaining()) {
        val length = body.get().toInt() and 0xFF
        if (length == 0 || body.remaining() < length + 4) return null
        val name = ByteArray(length).also(body::get).decodeToString()
        if ('/' in name || '\\' in name || ".." in name) return null
        val size = body.int.toLong() and 0xFFFFFFFFL
        if (size > body.remaining()) return null
        files[name] = ByteArray(size.toInt()).also(body::get)
    }
    return files
}
