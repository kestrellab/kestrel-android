package com.samgoldsteinm.kestrellab.netplay

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * The one UDP socket a room uses: the players' packets, STUN to learn this device's internet address, and a TURN relay for
 * when no direct path gets through. What comes through the relay is handed on as if it had come directly, marked as relayed.
 */
internal class NetSocket(private val received: (from: Endpoint, relayed: Boolean, data: ByteArray) -> Unit) {
    private val udp = DatagramSocket(InetSocketAddress("0.0.0.0", 0))
    private val pending = ConcurrentHashMap<String, CompletableFuture<ByteArray>>()
    private val gone = CountDownLatch(1)

    /** This device as the internet sees it, and its address on the relay. */
    @Volatile var mapped: Endpoint? = null
        private set
    @Volatile var relayed: Endpoint? = null
        private set

    /** The tests' bad network: called with every packet to another player, and sends it late, twice or never. */
    @Volatile var tamper: ((relayed: Boolean, send: () -> Unit) -> Unit)? = null

    private class Relay(val server: Endpoint, val user: String, val realm: String, val key: ByteArray, @Volatile var nonce: String)

    @Volatile private var server: Endpoint? = null
    @Volatile private var relay: Relay? = null
    private val permitted = LinkedHashSet<Int>()

    init {
        runCatching { udp.receiveBufferSize = 1 shl 20 }
        thread(name = "netplay-udp", isDaemon = true) { receive() }
    }

    private val closed get() = gone.count == 0L

    private fun receive() {
        val buffer = ByteArray(65536)
        while (!closed) {
            val packet = DatagramPacket(buffer, buffer.size)
            try { udp.receive(packet) } catch (_: IOException) {
                if (udp.isClosed) return
                Thread.sleep(5)
                continue
            }
            val from = Endpoint.of(packet.address, packet.port) ?: continue
            try { handle(from, buffer.copyOf(packet.length)) } catch (error: RuntimeException) { NetplaySession.log("a packet couldn't be read: $error") }
        }
    }

    private fun handle(from: Endpoint, data: ByteArray) {
        if (!Stun.isStun(data)) return received(from, false, data)
        val type = Stun.type(data)
        if (type == Stun.DATA) {
            if (from != server) return
            val attributes = Stun.attributes(data)
            received(Stun.readXor(attributes[Stun.PEER]) ?: return, true, attributes[Stun.PAYLOAD] ?: return)
        } else if (type and 0x0100 != 0) pending.remove(Stun.transaction(data))?.complete(data)
    }

    /** To another player. Never throws: a path that can't be used is one that doesn't answer. */
    fun send(to: Endpoint, viaRelay: Boolean, data: ByteArray) {
        val send = {
            if (!viaRelay) write(to, data)
            else relay?.let { write(it.server, Stun.Builder(Stun.SEND).add(Stun.PEER, to).add(Stun.PAYLOAD, data).build()) }
            Unit
        }
        tamper?.invoke(viaRelay, send) ?: send()
    }

    private fun write(to: Endpoint, data: ByteArray) {
        if (closed) return
        try { udp.send(DatagramPacket(data, data.size, to.socketAddress)) } catch (_: IOException) {} catch (_: SecurityException) {}
    }

    /** Asks a STUN or TURN server, again after half a second and after one more. Null when nothing answers. */
    private fun ask(id: ByteArray, message: ByteArray, server: Endpoint): ByteArray? {
        val answer = CompletableFuture<ByteArray>()
        pending[id.hex()] = answer
        try {
            for (wait in longArrayOf(500, 1000, 2000)) {
                if (closed) return null
                write(server, message)
                try { return answer.get(wait, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) {} catch (_: ExecutionException) { return null }
            }
            return null
        } finally { pending.remove(id.hex()) }
    }

    /** Learns this device's internet address. Takes as long as the server does. */
    fun map(server: Endpoint) {
        val request = Stun.Builder(Stun.BINDING)
        val found = Stun.attributes(ask(request.id, request.build(), server) ?: return)
        mapped = Stun.readXor(found[Stun.XOR_MAPPED]) ?: Stun.readPlain(found[Stun.MAPPED]) ?: return
    }

    /** Opens a relay and keeps it until the socket closes. False when the server won't or doesn't answer. */
    fun allocate(server: Endpoint, user: String, password: String): Boolean {
        this.server = server
        val first = Stun.Builder(Stun.ALLOCATE).add(Stun.TRANSPORT, Stun.UDP)
        // The server refuses the first request, and says in that answer what to sign the next one with.
        val challenge = Stun.attributes(ask(first.id, first.build(), server) ?: return false)
        if (Stun.error(challenge) != 401) return false
        val realm = challenge[Stun.REALM]?.decodeToString() ?: return false
        val opening = Relay(server, user, realm, Stun.key(user, realm, password), challenge[Stun.NONCE]?.decodeToString().orEmpty())
        val answer = signed(opening, Stun.ALLOCATE) { add(Stun.TRANSPORT, Stun.UDP).add(Stun.LIFETIME, Stun.lifetime(600)) } ?: return false
        if (Stun.type(answer) != Stun.ALLOCATE or Stun.SUCCESS) return false
        val found = Stun.attributes(answer)
        val address = Stun.readXor(found[Stun.RELAYED]) ?: return false
        if (mapped == null) mapped = Stun.readXor(found[Stun.XOR_MAPPED])
        relay = opening
        relayed = address
        thread(name = "netplay-relay", isDaemon = true) {
            // It lasts 10 minutes, and its permissions 5.
            while (!gone.await(4, TimeUnit.MINUTES)) {
                signed(opening, Stun.REFRESH) { add(Stun.LIFETIME, Stun.lifetime(600)) }
                permit(emptyList())
            }
        }
        return true
    }

    /** Lets these addresses, and those before them, send to this device through its relay. */
    fun permit(peers: Collection<Endpoint>) {
        val relay = relay ?: return
        val all = synchronized(permitted) {
            permitted += peers.map { it.address }
            permitted.toList()
        }
        if (all.isNotEmpty()) signed(relay, Stun.PERMIT) { all.forEach { add(Stun.PEER, Endpoint(it, 0)) } }
    }

    private fun Stun.Builder.login(relay: Relay) =
        add(Stun.USERNAME, relay.user).add(Stun.REALM, relay.realm).add(Stun.NONCE, relay.nonce).build(relay.key)

    /** A signed request. When the server has moved on to a new nonce (438), once more with that. */
    private fun signed(relay: Relay, type: Int, fill: Stun.Builder.() -> Unit): ByteArray? {
        repeat(2) {
            val request = Stun.Builder(type).apply(fill)
            val answer = ask(request.id, request.login(relay), relay.server) ?: return null
            val attributes = Stun.attributes(answer)
            if (Stun.error(attributes) != 438) return answer
            relay.nonce = attributes[Stun.NONCE]?.decodeToString() ?: return answer
        }
        return null
    }

    /** This device on its own networks, and on itself, for two copies on one machine. */
    fun local(): List<Endpoint> {
        val port = udp.localPort
        val found = mutableListOf(Endpoint(0x7F000001, port))
        runCatching {
            for (network in NetworkInterface.getNetworkInterfaces()) {
                if (!network.isUp || network.isLoopback) continue
                for (address in network.inetAddresses) Endpoint.of(address, port)?.let(found::add)
            }
        }
        return found.distinct()
    }

    /** Gives the relay back and closes. */
    fun close() {
        relay?.let { write(it.server, Stun.Builder(Stun.REFRESH).add(Stun.LIFETIME, Stun.lifetime(0)).login(it)) }
        gone.countDown()
        udp.close()
    }

    companion object {
        /** "stun:host:port" or "turn:host:port?transport=udp" as an address. Null for TCP, and for a name that isn't known. */
        fun resolve(url: String): Endpoint? {
            val (place, query) = url.substringAfter(':').split('?', limit = 2).let { it[0] to it.getOrNull(1) }
            if (query != null && !query.contains("transport=udp", ignoreCase = true)) return null
            val port = place.substringAfterLast(':', "").toIntOrNull() ?: 3478
            return try {
                InetAddress.getAllByName(place.substringBeforeLast(':')).firstOrNull { it is Inet4Address }?.let { Endpoint.of(it, port) }
            } catch (_: IOException) { null }
        }
    }
}
