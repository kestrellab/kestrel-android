package com.samgoldsteinm.kestrellab.netplay

import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.experimental.xor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The lobby on this machine: what server/lobby in kestrel-windows does, for one room. */
internal class TestLobby(private val iceServers: JsonArray = JsonArray(emptyList())) {
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val address = "http://127.0.0.1:${server.localPort}"
    private val guests = CopyOnWriteArrayList<Guest>()

    /** Everything players said to each other, to check what goes out. */
    val signals = CopyOnWriteArrayList<JsonObject>()

    private inner class Guest(val socket: Socket) {
        val id = "id" + counter++
        var name: String? = null

        fun send(message: JsonObject) {
            val text = message.toString().toByteArray()
            val frame = ByteBuffer.allocate(text.size + 10).put(0x81.toByte())
            if (text.size < 126) frame.put(text.size.toByte()) else if (text.size < 65536) frame.put(126).putShort(text.size.toShort()) else frame.put(127).putLong(text.size.toLong())
            frame.put(text)
            synchronized(this) { runCatching { socket.getOutputStream().write(frame.array(), 0, frame.position()) } }
        }
    }

    private var counter = 0

    init { thread(isDaemon = true) { while (true) { val socket = try { server.accept() } catch (_: IOException) { break }; thread(isDaemon = true) { runCatching { serve(socket) } } } } }

    private fun serve(socket: Socket) {
        val input = DataInputStream(socket.getInputStream().buffered())
        val head = mutableListOf<String>()
        while (true) { @Suppress("DEPRECATION") val line = input.readLine() ?: return; if (line.isEmpty()) break; head += line }
        val output = socket.getOutputStream()
        if (head[0] == "POST /rooms HTTP/1.1") {
            val body = """{"code":"ABC234"}"""
            output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
            return socket.close()
        }
        check(head[0] == "GET /rooms/ABC234 HTTP/1.1") { head[0] }
        val key = head.first { it.startsWith("Sec-WebSocket-Key:") }.substringAfter(": ")
        output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: ${LobbyClient.accept(key)}\r\n\r\n".toByteArray())
        val me = Guest(socket)
        if (guests.size >= 4) { me.send(buildJsonObject { put("t", "full") }); return socket.close() }
        guests += me
        try {
            while (true) {
                val first = input.readUnsignedByte()
                val second = input.readUnsignedByte()
                check(second and 0x80 != 0) { "a client's frame must be masked" }
                val size = when (val short = second and 0x7F) { 126 -> input.readUnsignedShort(); 127 -> input.readLong().toInt(); else -> short }
                val mask = ByteArray(4).also(input::readFully)
                val body = ByteArray(size).also(input::readFully)
                for (i in body.indices) body[i] = body[i] xor mask[i and 3]
                if (first and 0x0F == 1) said(me, Json.parseToJsonElement(body.decodeToString()).jsonObject)
            }
        } catch (_: IOException) {} finally {
            guests -= me
            others(me).forEach { it.send(buildJsonObject { put("t", "left"); put("id", me.id) }) }
        }
    }

    private fun others(me: Guest) = guests.filter { it !== me && it.name != null }

    private fun said(me: Guest, message: JsonObject) {
        when (message.text("t")) {
            "hello" -> {
                check(message.text("app") in setOf("kestrel-android", "kestrel-windows") && message.text("v") == "1")
                val host = others(me).firstOrNull() ?: me
                me.name = message.text("name")
                me.send(buildJsonObject { put("t", "joined"); put("you", me.id); put("host", host.id); put("players", buildJsonArray {}); put("iceServers", iceServers) })
                others(me).forEach { it.send(buildJsonObject { put("t", "peer"); put("id", me.id); put("name", me.name) }) }
            }
            "signal" -> {
                val data = message["data"]!!.jsonObject
                signals += data
                guests.firstOrNull { it.id == message.text("to") }?.send(buildJsonObject { put("t", "signal"); put("from", me.id); put("data", data) })
            }
        }
    }

    fun close() { server.close(); guests.forEach { runCatching { it.socket.close() } } }
}

/**
 * A STUN and TURN server on this machine, as strict as a real one: a login, a nonce that goes stale once, and no packets without
 * a permission. The addresses that it gives out (203.0.113.x) exist only in here.
 */
internal class TestRelay {
    private val socket = DatagramSocket(0, InetAddress.getLoopbackAddress())
    private val key = Stun.key("player", "kestrel.test", "secret")

    private class Place(val relayed: Endpoint) { val permitted = mutableSetOf<Int>() }

    private val places = LinkedHashMap<Endpoint, Place>()
    @Volatile var nonce = "first"
    @Volatile var carried = 0
    @Volatile var refused = 0
    val given: Int get() = synchronized(places) { places.size }

    val servers: JsonArray = buildJsonArray {
        add(buildJsonObject { put("urls", "stun:127.0.0.1:${socket.localPort}") })
        add(buildJsonObject { put("urls", "turn:127.0.0.1:${socket.localPort}?transport=tcp"); put("username", "wrong"); put("credential", "wrong") })
        add(buildJsonObject { put("urls", buildJsonArray { add("turn:127.0.0.1:${socket.localPort}?transport=udp") }); put("username", "player"); put("credential", "secret") })
    }

    init {
        thread(isDaemon = true) {
            val buffer = ByteArray(65536)
            while (true) {
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (_: IOException) { break }
                handle(Endpoint.of(packet.address, packet.port)!!, buffer.copyOf(packet.length))
            }
        }
    }

    private fun reply(to: Endpoint, data: ByteArray) { socket.send(DatagramPacket(data, data.size, to.socketAddress)) }

    private fun signed(data: ByteArray): Boolean {
        // The signature is the last 24 bytes, and covers everything before it.
        val start = data.size - 24
        if (start < 20 || ByteBuffer.wrap(data).getShort(start).toInt() != Stun.INTEGRITY) return false
        return Stun.sign(key, data.copyOf(start)).contentEquals(data.copyOfRange(start + 4, data.size))
    }

    private fun handle(from: Endpoint, data: ByteArray) = synchronized(places) {
        val type = Stun.type(data)
        val id = data.copyOfRange(8, 20)
        val attributes = Stun.attributes(data)
        fun answer(success: Boolean, fill: Stun.Builder.() -> Unit = {}) = reply(from, Stun.Builder(type or if (success) 0x0100 else 0x0110, id).apply(fill).build())
        fun error(code: Int) = answer(false) { add(Stun.ERROR, byteArrayOf(0, 0, (code / 100).toByte(), (code % 100).toByte())); add(Stun.REALM, "kestrel.test"); add(Stun.NONCE, nonce) }
        when (type) {
            Stun.BINDING -> answer(true) { add(Stun.XOR_MAPPED, Endpoint.parse("198.51.100.7:${from.port}")!!) }
            Stun.SEND -> {
                val mine = places[from] ?: return
                val to = Stun.readXor(attributes[Stun.PEER]) ?: return
                val other = places.entries.firstOrNull { it.value.relayed == to } ?: return
                if (to.address !in mine.permitted || mine.relayed.address !in other.value.permitted) { refused++; return }
                carried++
                reply(other.key, Stun.Builder(Stun.DATA).add(Stun.PEER, mine.relayed).add(Stun.PAYLOAD, attributes[Stun.PAYLOAD]!!).build())
            }
            else -> {
                if (Stun.USERNAME !in attributes) return error(401)
                if (!signed(data) || attributes[Stun.USERNAME]!!.decodeToString() != "player") return error(401)
                if (attributes[Stun.NONCE]!!.decodeToString() != nonce) return error(438)
                when (type) {
                    Stun.ALLOCATE -> {
                        val place = places.getOrPut(from) { Place(Endpoint.parse("203.0.113.${places.size + 1}:5000")!!) }
                        // From now on everyone has to notice that the nonce is a new one.
                        nonce += "+"
                        answer(true) { add(Stun.RELAYED, place.relayed); add(Stun.LIFETIME, Stun.lifetime(600)) }
                    }
                    Stun.PERMIT -> {
                        Stun.readXor(attributes[Stun.PEER])?.let { places[from]?.permitted?.add(it.address) }
                        allPeers(data).forEach { places[from]?.permitted?.add(it.address) }
                        answer(true)
                    }
                    Stun.REFRESH -> {
                        if (ByteBuffer.wrap(attributes[Stun.LIFETIME]!!).int == 0) places.remove(from)
                        answer(true)
                    }
                }
            }
        }
    }

    private fun allPeers(data: ByteArray): List<Endpoint> {
        val found = mutableListOf<Endpoint>()
        val buffer = ByteBuffer.wrap(data)
        var at = 20
        while (at + 4 <= data.size) {
            val size = buffer.getShort(at + 2).toInt() and 0xFFFF
            if (buffer.getShort(at).toInt() == Stun.PEER) Stun.readXor(data.copyOfRange(at + 4, at + 4 + size))?.let(found::add)
            at += 4 + (size + 3) / 4 * 4
        }
        return found
    }

    fun close() = socket.close()
}
