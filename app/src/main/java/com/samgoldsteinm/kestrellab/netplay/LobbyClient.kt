package com.samgoldsteinm.kestrellab.netplay

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread
import kotlin.experimental.xor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject

/**
 * The lobby: a room code, and the few messages players swap to find each other. No game data goes through it. This is also the
 * small part of a WebSocket (RFC 6455) it needs: text both ways, pings, and messages in pieces.
 */
internal class LobbyClient(private val address: String) {
    private val random = SecureRandom()
    private val gone = CountDownLatch(1)
    private var socket: Socket? = null

    /** A new room's code. */
    fun newRoom(): String {
        val request = URI("$address/rooms").toURL().openConnection() as HttpURLConnection
        try {
            request.requestMethod = "POST"
            request.connectTimeout = 10_000
            request.readTimeout = 10_000
            request.useCaches = false
            request.doOutput = true
            request.setFixedLengthStreamingMode(0)
            request.outputStream.close()
            if (request.responseCode != 200) throw IOException("the lobby answered ${request.responseCode}")
            val answer = Json.parseToJsonElement(request.inputStream.use { it.readBytes().decodeToString() }) as? JsonObject
            return answer?.text("code")?.takeIf { it.isNotEmpty() } ?: throw IOException("the lobby gave no room code")
        } catch (error: IllegalArgumentException) {
            throw IOException("the lobby's answer couldn't be read", error)
        } finally { request.disconnect() }
    }

    /** Enters a room. [listen] then hands on what comes. */
    fun connect(code: String, name: String) {
        val place = URI(address)
        val secure = place.scheme == "https"
        val port = if (place.port > 0) place.port else if (secure) 443 else 80
        val plain = Socket()
        synchronized(this) {
            if (gone.count == 0L) throw IOException("closed")
            socket = plain
        }
        plain.connect(InetSocketAddress(place.host, port), 10_000)
        plain.soTimeout = 10_000
        plain.tcpNoDelay = true
        if (secure) {
            val wrapped = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, place.host, port, true) as SSLSocket
            // Without this the certificate is checked, but not that it is this lobby's.
            wrapped.sslParameters = wrapped.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            wrapped.startHandshake()
            synchronized(this) { socket = wrapped }
        }
        val open = socket!!
        val key = Base64.getEncoder().encodeToString(ByteArray(16).also(random::nextBytes))
        open.getOutputStream().write(
            ("GET /rooms/$code HTTP/1.1\r\nHost: ${place.authority}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray(),
        )
        input = DataInputStream(BufferedInputStream(open.getInputStream()))
        val answer = head()
        val accepted = answer.drop(1).any { it.substringBefore(':').equals("Sec-WebSocket-Accept", ignoreCase = true) && it.substringAfter(':').trim() == accept(key) }
        if (answer.first().split(' ').getOrNull(1) != "101" || !accepted) throw IOException("the lobby didn't let this device in")
        // Every ping below is answered, so a minute of silence means that the connection is gone.
        open.soTimeout = 65_000
        send(buildJsonObject { put("t", "hello"); put("name", name); put("app", "kestrel-android"); put("v", 1) })
        thread(name = "netplay-lobby-ping", isDaemon = true) {
            while (!gone.await(20, TimeUnit.SECONDS)) if (!write(PING, ByteArray(0))) break
        }
    }

    private lateinit var input: DataInputStream

    private fun head(): List<String> {
        val bytes = ByteArrayOutputStream()
        var line = 0
        while (true) {
            val next = input.readUnsignedByte()
            bytes.write(next)
            if (bytes.size() > 16 * 1024) throw IOException("the lobby's answer is too long")
            if (next == '\n'.code) { if (line == 0) break else line = 0 } else if (next != '\r'.code) line++
        }
        return bytes.toString("UTF-8").trim().split("\r\n")
    }

    /** Hands on every message until the connection ends. */
    fun listen(message: (JsonObject) -> Unit) {
        val whole = ByteArrayOutputStream()
        try {
            while (true) {
                val first = input.readUnsignedByte()
                val second = input.readUnsignedByte()
                val size = when (val short = second and 0x7F) { 126 -> input.readUnsignedShort().toLong(); 127 -> input.readLong(); else -> short.toLong() }
                if (second and 0x80 != 0 || size < 0 || size + whole.size() > 1 shl 20) return
                val body = ByteArray(size.toInt()).also(input::readFully)
                when (first and 0x0F) {
                    CLOSE -> return
                    PING -> write(PONG, body)
                    PONG -> {}
                    else -> {
                        whole.write(body)
                        if (first and 0x80 == 0) continue
                        val text = whole.toByteArray().decodeToString()
                        whole.reset()
                        val json = try { Json.parseToJsonElement(text) as? JsonObject } catch (_: IllegalArgumentException) { null }
                        if (json != null) message(json)
                    }
                }
            }
        } catch (_: IOException) {} finally { close() }
    }

    fun send(message: JsonObject) { write(TEXT, message.toString().toByteArray()) }

    fun signal(to: String, data: JsonObject) = send(buildJsonObject { put("t", "signal"); put("to", to); put("data", data) })

    /** One whole message. What a client sends is masked. */
    private fun write(kind: Int, body: ByteArray): Boolean {
        val mask = ByteArray(4).also(random::nextBytes)
        val head = ByteBuffer.allocate(14).put((0x80 or kind).toByte())
        when {
            body.size < 126 -> head.put((0x80 or body.size).toByte())
            body.size < 65536 -> head.put((0x80 or 126).toByte()).putShort(body.size.toShort())
            else -> head.put((0x80 or 127).toByte()).putLong(body.size.toLong())
        }
        head.put(mask)
        val frame = head.array().copyOf(head.position()) + ByteArray(body.size) { body[it] xor mask[it and 3] }
        return try {
            synchronized(random) { (socket ?: return false).getOutputStream().run { write(frame); flush() } }
            true
        } catch (_: IOException) { false }
    }

    fun close() {
        gone.countDown()
        val open = synchronized(this) { socket }
        runCatching { open?.close() }
    }

    companion object {
        /** Kestrel Lab's own, which the iPhone and Windows use too. */
        const val ADDRESS = "https://kestrel-lobby.kestrellab.workers.dev"

        private const val TEXT = 1
        private const val CLOSE = 8
        private const val PING = 9
        private const val PONG = 10

        /** What a server answers a key with, to show that it speaks WebSocket. */
        fun accept(key: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
    }
}

/** A text or number as text; null when it is missing, null or something else. */
internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
