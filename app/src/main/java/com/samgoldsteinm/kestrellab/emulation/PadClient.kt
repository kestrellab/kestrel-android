package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Base64
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.sync.Share
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * This phone as a controller for Kestrel Lab on a PC, an iPhone or another Android, by the protocol the three share
 * (docs/phone-pad.md of the Windows app, version 1): found by Bonjour (`_kestrelpad._tcp`) or by an address, let in with
 * the six digits the other device shows. While connected, the touch buttons of the console being played there go to it,
 * by position, and its rumble comes back. In a Wii game this phone points like a Wii Remote and its tilt and turn go along,
 * as the iPhone's do; for other consoles its motion goes only with the Motion switch on.
 */
object PadClient {
    private const val TAG = "kestrel-padclient"

    enum class Phase { Idle, Connecting, Connected, Failed }

    var phase by mutableStateOf(Phase.Idle)
        private set
    /** Why the last try ended, in words for the player. */
    var problem by mutableStateOf<String?>(null)
        private set
    /** The device being played on, as it calls itself. */
    var other by mutableStateOf("")
        private set
    /** This phone's player there; 0 while it has no seat. */
    var player by mutableStateOf(0)
        private set
    /** The console played there, or null in its menus. */
    var system by mutableStateOf<GameSystem?>(null)
        private set
    /** The Motion switch on the controller screen: this phone's tilt and turn are sent, whatever is played there. */
    var sendsMotion by mutableStateOf(false)
        private set
    /** A Wii game is played there: this phone aims its pointer, and can be recentred. */
    val aims: Boolean get() = phase == Phase.Connected && system == GameSystem.Wii

    /** Kestrel Labs found on the network, by name. */
    val found = mutableStateListOf<String>()

    /** The controller screen is showing: the touch buttons come here instead of to a game. */
    val active: Boolean get() = phase == Phase.Connecting || phase == Phase.Connected

    private val lock = Any()
    @Volatile private var link: Link? = null
    private var buttons = 0
    private var sticks = IntArray(4)
    private var triggers = IntArray(2)
    private var guideUntil = 0L
    /** Tried again after a drop, for two minutes, with the same address and code. */
    private var again: Pair<InetSocketAddress, String>? = null
    private var againUntil = 0L

    // ---- Finding --------------------------------------------------------------------------------------------------

    private val nsd get() = KestrelApp.context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val services = mutableMapOf<String, NsdServiceInfo>()
    private var browsing = false
    private val browser = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) {}
        override fun onDiscoveryStopped(type: String) {}
        override fun onStartDiscoveryFailed(type: String, error: Int) { browsing = false }
        override fun onStopDiscoveryFailed(type: String, error: Int) {}
        override fun onServiceFound(info: NsdServiceInfo) {
            // This device itself, while it takes phones.
            if (PhonePads.running && info.serviceName == Share.deviceName) return
            main { services[info.serviceName] = info; if (info.serviceName !in found) { found.add(info.serviceName); found.sort() } }
        }
        override fun onServiceLost(info: NsdServiceInfo) { main { services.remove(info.serviceName); found.remove(info.serviceName) } }
    }

    fun startLooking() {
        if (browsing) return
        browsing = true
        runCatching { nsd.discoverServices("_kestrelpad._tcp", NsdManager.PROTOCOL_DNS_SD, browser) }.onFailure { browsing = false }
    }

    fun stopLooking() {
        if (!browsing) return
        browsing = false
        runCatching { nsd.stopServiceDiscovery(browser) }
        found.clear()
        services.clear()
    }

    // ---- Connecting -----------------------------------------------------------------------------------------------

    /** One found on the network, with the code it shows. */
    fun connectTo(name: String, code: String) {
        val info = services[name] ?: return fail("$name is no longer on the network.")
        if (!codeOk(code)) return fail("Enter the 6-digit code $name shows.")
        other = name
        start()
        @Suppress("DEPRECATION")
        runCatching {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, error: Int) { main { fail("Couldn't reach $name. Check that both are on the same Wi-Fi.") } }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    @Suppress("DEPRECATION") val host = info.host ?: return main { fail("Couldn't reach $name.") }
                    main { if (phase == Phase.Connecting && other == name) open(InetSocketAddress(host, info.port), code) }
                }
            })
        }.onFailure { fail("Couldn't reach $name. Try again in a moment.") }
    }

    /** The address shown with the other device's QR code (`http://<ip>:47820/?k=<code>`), or an address typed by hand. */
    fun connectAt(address: String, code: String) {
        val text = address.trim().let { if ("://" in it) it else "http://$it" }
        val parsed = runCatching { URI(text) }.getOrNull()
        val host = parsed?.host
        if (host.isNullOrEmpty()) return fail("That isn't an address.")
        val key = code.filter(Char::isDigit).ifEmpty { parsed.rawQuery?.split('&')?.firstOrNull { it.startsWith("k=") }?.substring(2).orEmpty() }
        if (!codeOk(key)) return fail("Enter the 6-digit code the other device shows.")
        other = host
        start()
        thread(name = "pad-client-resolve", isDaemon = true) {
            val target = runCatching { InetSocketAddress(host, if (parsed.port > 0) parsed.port else PhonePads.PORT) }.getOrNull()
            main { if (target == null || target.isUnresolved) fail("Couldn't find $host.") else if (phase == Phase.Connecting) open(target, key) }
        }
    }

    fun disconnect() {
        again = null
        val was = link
        link = null
        was?.close(goodbye = true)
        phase = Phase.Idle
        problem = null
        quiet()
    }

    /** Clears a problem once read. */
    fun dismiss() { if (phase == Phase.Failed) phase = Phase.Idle; problem = null }

    private fun codeOk(code: String) = code.length == 6 && code.all(Char::isDigit)

    private fun start() {
        again = null
        link?.close(goodbye = false)
        link = null
        problem = null
        player = 0
        system = null
        phase = Phase.Connecting
    }

    private fun fail(why: String) {
        again = null
        link?.close(goodbye = false)
        link = null
        phase = Phase.Failed
        problem = why
        quiet()
    }

    private fun open(target: InetSocketAddress, code: String) {
        val next = Link(target, code)
        link = next
        next.begin()
    }

    // ---- What is held ---------------------------------------------------------------------------------------------

    /** The touch buttons, in libretro's numbers, and both sticks from -1 to 1 (y down). On the main thread. */
    fun touch(pressed: Int, x: Float, y: Float, x2: Float, y2: Float) {
        var bits = 0
        for ((button, bit) in POSITIONS) if (pressed and button != 0) bits = bits or (1 shl bit)
        synchronized(lock) {
            buttons = bits
            sticks = intArrayOf(axis(x), axis(y), axis(x2), axis(y2))
            triggers = intArrayOf(if (pressed and Pad.L2 != 0) 32767 else 0, if (pressed and Pad.R2 != 0) 32767 else 0)
        }
        link?.sendPad()
    }

    /** The other device's pause menu: a short press of its Guide button. */
    fun guide() {
        synchronized(lock) { guideUntil = System.currentTimeMillis() + 150 }
        link?.sendPad()
    }

    private fun axis(value: Float) = (value.coerceIn(-1f, 1f) * 32767).toInt()

    private fun padMessage(): String = synchronized(lock) {
        val guide = System.currentTimeMillis() < guideUntil
        buildJsonObject {
            put("t", "pad"); put("b", buttons or if (guide) 1 shl 5 else 0)
            put("lx", sticks[0]); put("ly", sticks[1]); put("rx", sticks[2]); put("ry", sticks[3]); put("lt", triggers[0]); put("rt", triggers[1])
        }.toString()
    }

    private fun quiet() {
        synchronized(lock) { buttons = 0; sticks = IntArray(4); triggers = IntArray(2) }
        shake(0.0, 0.0)
        if (phase != Phase.Connected) sense()
    }

    // ---- Motion ---------------------------------------------------------------------------------------------------

    private val aim = WiiMotion.Aim()
    private val accel = floatArrayOf(0f, 0f, WiiMotion.G)
    @Volatile private var lastAim: FloatArray? = null
    @Volatile private var aiming = false
    @Volatile private var moving = false
    private val sensors = WiiMotion.DeviceSensors(::feed)

    fun motion(on: Boolean) { sendsMotion = on; sense() }

    /** Where this phone points now becomes the middle of the other device's picture. */
    fun recenter() { aim.recenter() }

    /** The sensors run while connected and wanted: always in a Wii game, else with the Motion switch on. Main thread. */
    private fun sense() {
        val connected = phase == Phase.Connected
        val wii = connected && system == GameSystem.Wii
        if (wii && !aiming) { aim.recenter(); lastAim = null }
        aiming = wii
        moving = connected && (sendsMotion || wii)
        sensors.want(motion = moving, rotation = aiming)
    }

    /**
     * A reading of this phone's sensors, or a stand-in's (the self-test), sent as the iPhone sends them: turning in degrees
     * a second, acceleration with gravity in g, in the phone's axes the iPhone's way; and where it points, in a Wii game.
     */
    fun feed(type: Int, values: FloatArray) {
        when (type) {
            android.hardware.Sensor.TYPE_ACCELEROMETER -> for (i in 0..2) accel[i] = -values[i] / WiiMotion.G
            android.hardware.Sensor.TYPE_GYROSCOPE -> if (moving) {
                val degrees = (180 / Math.PI).toFloat()
                link?.sendNow("{\"t\":\"motion\",\"g\":[${"%.2f,%.2f,%.2f".format(java.util.Locale.ROOT, values[0] * degrees, values[1] * degrees, values[2] * degrees)}]," +
                    "\"a\":[${"%.3f,%.3f,%.3f".format(java.util.Locale.ROOT, accel[0], accel[1], accel[2])}]}")
            }
            android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR -> if (aiming) {
                val spot = aim.spot(values)
                val last = lastAim
                if (last != null && kotlin.math.abs(last[0] - spot[0]) < 0.001f && kotlin.math.abs(last[1] - spot[1]) < 0.001f) return
                lastAim = spot
                link?.sendNow("{\"t\":\"aim\",\"x\":${"%.4f".format(java.util.Locale.ROOT, spot[0])},\"y\":${"%.4f".format(java.util.Locale.ROOT, spot[1])}}")
            }
        }
    }

    // ---- Rumble ---------------------------------------------------------------------------------------------------

    private val vibrator: Vibrator? get() = runCatching {
        (KestrelApp.context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    }.getOrNull()

    private fun shake(strong: Double, weak: Double) {
        val v = vibrator ?: return
        val most = maxOf(strong, weak).coerceIn(0.0, 1.0)
        runCatching {
            if (most <= 0.01) v.cancel()
            // Long enough to last until the next message: the other device sends one when it changes.
            else v.vibrate(VibrationEffect.createOneShot(2000, (most * 255).toInt().coerceIn(1, 255)))
        }
    }

    // ---- The connection -------------------------------------------------------------------------------------------

    private fun main(work: () -> Unit) { KestrelApp.scope.launch(Dispatchers.Main) { work() } }

    /** One WebSocket to the other device. Its threads end when it closes. */
    private class Link(private val target: InetSocketAddress, private val code: String) {
        private val socket = Socket()
        @Volatile private var closed = false
        private var output: OutputStream? = null
        private val random = SecureRandom()
        /** The other device has said welcome: from then on a drop is tried again. */
        @Volatile private var welcomed = false

        fun begin() = thread(name = "pad-client", isDaemon = true) {
            try {
                socket.connect(target, 5000)
                socket.tcpNoDelay = true
                socket.soTimeout = 10_000
                val out = socket.getOutputStream()
                val input = DataInputStream(socket.getInputStream().buffered())
                val key = Base64.encodeToString(ByteArray(16).also(random::nextBytes), Base64.NO_WRAP)
                out.write(("GET /pad HTTP/1.1\r\nHost: ${target.hostString}:${target.port}\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray())
                out.flush()
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) {
                    val next = input.read()
                    if (next < 0 || head.length > 16_384) throw IOException("no answer")
                    head.append(next.toChar())
                }
                if (!head.startsWith("HTTP/1.1 101")) throw IOException("not a Kestrel Lab")
                output = out
                val name = com.samgoldsteinm.kestrellab.emulation.OnlinePlay.name
                send(buildJsonObject { put("t", "hello"); put("k", code); put("name", name); put("app", "kestrel-android"); put("v", 1) }.toString())
                // At least four times a second, so the other device knows this one is still here. The other device only
                // speaks when something changes, so its silence means nothing: a send that fails is what ends the link.
                thread(name = "pad-client-beat", isDaemon = true) {
                    while (!closed) {
                        try { sendPadNow() } catch (_: Exception) { runCatching { socket.close() }; break }
                        Thread.sleep(200)
                    }
                }
                socket.soTimeout = 0
                while (!closed) {
                    val text = read(input) ?: break
                    handle(text)
                }
            } catch (error: Exception) {
                if (!closed) Log.i(TAG, "connection ended: ${error.javaClass.simpleName}")
            } finally {
                val wasClosed = closed
                close(goodbye = false)
                if (!wasClosed) main { lost(this) }
            }
        }

        private fun handle(text: String) {
            val message = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            fun word(key: String) = (message[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            when (word("t")) {
                "welcome" -> {
                    welcomed = true
                    val seat = (message["player"] as? JsonPrimitive)?.intOrNull ?: 0
                    val console = word("system")?.let(GameSystem::of)
                    main {
                        if (link !== this) return@main
                        if (console != system) quiet()
                        player = seat
                        system = console
                        phase = Phase.Connected
                        sense()
                        again = target to code
                        againUntil = 0
                    }
                }
                "denied" -> {
                    val why = word("why")
                    closed = true
                    main {
                        if (link !== this) return@main
                        // Back within seconds of a drop, this phone's old place may still be taken: try again.
                        if (why == "full" && againUntil != 0L) { lost(this); return@main }
                        fail(when (why) {
                            "code" -> "That code didn't match. Check the code and try again."
                            "full" -> "Four phones are already connected to $other."
                            "off" -> "Phones as controllers is off on $other. Turn it on in Kestrel Lab's settings there."
                            else -> "$other didn't accept the connection."
                        })
                    }
                }
                "rumble" -> {
                    val strong = (message["strong"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                    val weak = (message["weak"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                    shake(strong, weak)
                }
                "bye" -> {
                    closed = true
                    main { if (link === this) fail(if (word("why") == "removed") "$other let this phone go." else "$other ended the connection.") }
                }
            }
        }

        fun sendPad() { if (welcomed) thread(isDaemon = true) { runCatching { sendPadNow() } } }

        /** A message from this thread (the sensors' own), once welcomed. */
        fun sendNow(text: String) { if (welcomed && !closed) runCatching { send(text) } }

        private fun sendPadNow() { if (welcomed && !closed) send(padMessage()) }

        @Synchronized private fun send(text: String) {
            val out = output ?: return
            val data = text.toByteArray()
            val mask = ByteArray(4).also(random::nextBytes)
            val size = if (data.size < 126) byteArrayOf((0x80 or data.size).toByte()) else byteArrayOf((0x80 or 126).toByte(), (data.size shr 8).toByte(), data.size.toByte())
            val body = ByteArray(data.size) { (data[it].toInt() xor mask[it % 4].toInt()).toByte() }
            out.write(byteArrayOf(0x81.toByte()) + size + mask + body)
            out.flush()
        }

        /** The next text message, or null when the other side closed. */
        private fun read(input: DataInputStream): String? {
            var whole = ByteArray(0)
            while (true) {
                val first = input.read()
                if (first < 0) return null
                val second = input.readUnsignedByte()
                val size = when (val short = second and 127) { 126 -> input.readUnsignedShort(); 127 -> return null; else -> short }
                if (whole.size + size > 65_536) return null
                val mask = if (second and 128 != 0) ByteArray(4).also { input.readFully(it) } else null
                val data = ByteArray(size).also { input.readFully(it) }
                if (mask != null) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                when (first and 15) {
                    0, 1 -> whole += data
                    8 -> return null
                    9, 10 -> continue
                    else -> return null
                }
                if (first and 128 != 0) return whole.decodeToString()
            }
        }

        fun close(goodbye: Boolean) {
            if (goodbye && !closed && welcomed) runCatching { thread(isDaemon = true) { runCatching { send("""{"t":"bye"}""") }; runCatching { socket.close() } } }
            else runCatching { socket.close() }
            closed = true
        }
    }

    /** A drop that nobody asked for: tried again for two minutes, without asking for anything. */
    private fun lost(from: Link) {
        if (link !== from) return
        link = null
        val retry = again
        if (retry == null) return fail("Couldn't reach $other. Check that both are on the same Wi-Fi and that Kestrel Lab is open there.")
        val now = System.currentTimeMillis()
        if (againUntil == 0L) againUntil = now + 120_000
        if (now > againUntil) return fail("Lost $other. Check that both are on the same Wi-Fi.")
        phase = Phase.Connecting
        quiet()
        KestrelApp.scope.launch(Dispatchers.Main) {
            kotlinx.coroutines.delay(2000)
            if (phase == Phase.Connecting && link == null && again == retry) open(retry.first, retry.second)
        }
    }

    /** libretro's buttons to the protocol's bits by position: libretro B is the bottom face button, A the right, Y the left, X the top. */
    private val POSITIONS = listOf(Pad.B to 0, Pad.A to 1, Pad.Y to 2, Pad.X to 3, Pad.SELECT to 4, Pad.START to 6, Pad.L3 to 7, Pad.R3 to 8,
        Pad.L to 9, Pad.R to 10, Pad.UP to 11, Pad.DOWN to 12, Pad.LEFT to 13, Pad.RIGHT to 14)
}
