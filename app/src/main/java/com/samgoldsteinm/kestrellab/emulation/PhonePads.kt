package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.MainActivity
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.sync.Share
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Phones as controllers, by the protocol the Windows and iPhone apps share (docs/phone-pad.md of the Windows app,
 * version 1): a page with touch buttons for any phone's browser, and a WebSocket beside it for what they hold. Found by
 * Bonjour or the QR code, let in with the six digits, on the home network only and while the app is open.
 */
object PhonePads {
    const val PORT = 47_820
    private const val MOST = 4
    private const val TAG = "kestrel-phones"

    /** New each time this is turned on, or the app starts. */
    var code by mutableStateOf(newCode())
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** The phones that are connected, by their number. */
    val names = mutableStateMapOf<Int, String>()
    /** Player 1's phone says where it points, as Kestrel Lab on an iPhone or an Android does. A browser can't. */
    val aims: Boolean get() = Pads.phone(0)?.let { server?.phones?.get(it)?.aims } == true
    var running by mutableStateOf(false)
        private set

    private var screen: MainActivity? = null
    private var server: Server? = null

    private fun newCode() = "%06d".format(java.util.Locale.ROOT, SecureRandom().nextInt(1_000_000))

    fun turn(on: Boolean) {
        Prefs.phonePads = on
        problem = null
        if (on) { code = newCode(); start() } else stop(goodbye = true)
    }

    fun foreground(activity: MainActivity) { screen = activity; if (Prefs.phonePads) start() }

    /** Android stops an app's connections once it is out of sight. The phones come back by themselves, with the same code. */
    fun background() { screen = null; stop(goodbye = false) }

    private fun start() {
        if (server != null) return
        try {
            server = Server()
            running = true
            problem = null
        } catch (error: IOException) {
            Log.w(TAG, "can't listen", error)
            problem = "This couldn't start: another app is using the same connection. Close it and try again."
        }
    }

    private fun stop(goodbye: Boolean) {
        server?.stop(goodbye)
        server = null
        running = false
    }

    /** What the QR code carries. Null without a home network. Off the main thread. */
    fun link(): String? = Share.address()?.let { "http://$it:$PORT/?k=$code" }

    fun rumble(id: Int, strong: Float, weak: Float) { server?.phones?.get(id)?.rumble(strong, weak) }

    /** Lets one phone go: it is told so, and its place is free. It can come back with the code. */
    fun remove(id: Int) { server?.phones?.get(id)?.remove() }

    private fun home(address: InetAddress): Boolean = address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress ||
        (address is Inet6Address && (address.address[0].toInt() and 0xFE) == 0xFC)

    // ---- The door -------------------------------------------------------------------------------------------------

    private val numbers = AtomicInteger(-1000)
    private val wrongCodes = Any()

    private class Server {
        private val socket = ServerSocket()
        private val room = Semaphore(12)
        private val open = mutableSetOf<Socket>()
        val phones = ConcurrentHashMap<Int, Phone>()
        /** Everything sent to phones after they join: never from the main thread, and in order. */
        val sending = Executors.newSingleThreadExecutor { work -> Thread(work, "phone-pads-out").apply { isDaemon = true } }
        @Volatile private var closed = false
        private val nsd get() = KestrelApp.context.getSystemService(Context.NSD_SERVICE) as NsdManager
        private val announced = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { Log.w(TAG, "not announced: $error") }
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
        }

        init {
            try {
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(PORT))
            } catch (error: IOException) {
                runCatching { socket.close() }
                throw error
            }
            thread(name = "phone-pads", isDaemon = true) { accept() }
            // No "id" among the attributes: an iPhone takes a host that has one for another iPhone.
            runCatching {
                nsd.registerService(NsdServiceInfo().apply { serviceName = Share.deviceName; serviceType = "_kestrelpad._tcp"; port = PORT; setAttribute("v", "1") },
                    NsdManager.PROTOCOL_DNS_SD, announced)
            }.onFailure { Log.w(TAG, "not announced", it) }
        }

        fun stop(goodbye: Boolean) {
            closed = true
            runCatching { nsd.unregisterService(announced) }
            runCatching { socket.close() }
            sending.execute {
                if (goodbye) phones.values.forEach { runCatching { it.send(buildJsonObject { put("t", "bye") }) } }
                synchronized(open) { open.forEach { runCatching { it.close() } } }
            }
            sending.shutdown()
        }

        private fun accept() {
            while (true) {
                val client = try { socket.accept() } catch (_: IOException) { return }
                if (!home(client.inetAddress) || !room.tryAcquire()) { runCatching { client.close() }; continue }
                synchronized(open) { open += client }
                thread(name = "phone-pad", isDaemon = true) {
                    try {
                        client.tcpNoDelay = true
                        client.soTimeout = 10_000
                        serve(client)
                    } catch (_: IOException) {
                    } catch (error: Exception) {
                        Log.w(TAG, "a phone's connection failed", error)
                    } finally {
                        runCatching { client.close() }
                        synchronized(open) { open -= client }
                        room.release()
                    }
                }
            }
        }

        private fun serve(client: Socket) {
            val input = client.getInputStream().buffered()
            val output = client.getOutputStream()
            val lines = head(input) ?: return
            val first = lines.first().split(' ')
            if (first.size < 2 || first[0] != "GET") return
            val path = first[1].substringBefore('?')
            val key = lines.firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }?.substringAfter(':')?.trim()
            if (path == "/pad" && key != null) {
                val accept = Base64.encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()), Base64.NO_WRAP)
                output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
                output.flush()
                Phone(this, client, DataInputStream(input)).run()
                return
            }
            val found = path == "/" || path == "/index.html"
            val body = if (found) KestrelApp.context.assets.open("pad.html").use { it.readBytes() } else "Not found".toByteArray()
            output.write(("HTTP/1.1 ${if (found) "200 OK" else "404 Not Found"}\r\nContent-Type: ${if (found) "text/html; charset=utf-8" else "text/plain"}\r\n" +
                "Content-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
            output.write(body)
            output.flush()
        }

        private fun head(input: InputStream): List<String>? {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val next = input.read()
                if (next < 0 || head.length > 16_384) return null
                head.append(next.toChar())
            }
            return head.split("\r\n")
        }

        /** A number for one more, or null when all places are taken. */
        @Synchronized fun seat(phone: Phone): Int? = if (closed || phones.size >= MOST) null else numbers.decrementAndGet().also { phones[it] = phone }
    }

    // ---- One phone ------------------------------------------------------------------------------------------------

    private class Phone(private val server: Server, private val socket: Socket, private val input: DataInputStream) {
        private var id = 0
        @Volatile var aims = false
            private set
        private val hands = Hands()
        private var told: Pair<Int, String?>? = null
        private var shaking = 0

        fun run() {
            val hello = read() ?: return
            if (hello.word("t") != "hello") return
            if (!MessageDigest.isEqual(hello.word("k").orEmpty().toByteArray(), code.toByteArray())) {
                // Slowly and one at a time, so that trying every code would take days.
                synchronized(wrongCodes) { Thread.sleep(1000) }
                return send(buildJsonObject { put("t", "denied"); put("why", "code") })
            }
            val name = hello.word("name").orEmpty().filterNot { it.isISOControl() }.trim().take(40).ifEmpty { "Phone" }
            val id = server.seat(this) ?: return send(buildJsonObject { put("t", "denied"); put("why", "full") })
            this.id = id
            aims = hello.word("app") in setOf("kestrel-ios", "kestrel-android")
            main { names[id] = name; Pads.phoneJoined(id); welcome(); App.notice = "$name connected as a controller" }
            try {
                // Phones speak at least four times a second, so a quiet one is gone.
                socket.soTimeout = 3000
                while (true) {
                    val message = read() ?: return
                    when (message.word("t")) {
                        "pad" -> {
                            val pad = IntArray(AXES.size) { message.number(AXES[it]) }
                            main { hands.hold(id, pad); welcome() }
                        }
                        "aim" -> {
                            val x = message.real("x") ?: continue
                            val y = message.real("y") ?: continue
                            main { if (App.playing?.system == GameSystem.Wii && Pads.player(id) == 1 && Session.liningUp == null) Native.aim(x, y) }
                        }
                        // Its tilt and turn, which move its player's Wii Remote (WiiMotion).
                        "motion" -> {
                            val turning = message.reals("g") ?: continue
                            val acceleration = message.reals("a") ?: continue
                            main { if (App.playing?.system == GameSystem.Wii && Session.online == null) WiiMotion.phone(Pads.player(id) - 1, turning, acceleration) }
                        }
                        "bye" -> return
                    }
                }
            } finally {
                server.phones.remove(id)
                main { WiiMotion.phoneGone(Pads.player(id) - 1); hands.drop(id); Pads.phoneLeft(id); names.remove(id); App.notice = "$name disconnected" }
            }
        }

        /** The player's number and the console being played, whenever either changes. On the main thread. */
        private fun welcome() {
            val now = Pads.player(id) to App.playing?.system?.id
            if (now == told) return
            told = now
            later(buildJsonObject { put("t", "welcome"); put("player", now.first); put("system", now.second) })
        }

        /** On the main thread, some thirty times a second: only changes are sent. */
        fun rumble(strong: Float, weak: Float) {
            val now = (strong.coerceIn(0f, 1f) * 100).roundToInt() * 1000 + (weak.coerceIn(0f, 1f) * 100).roundToInt()
            if (now == shaking) return
            shaking = now
            later(buildJsonObject { put("t", "rumble"); put("strong", now / 1000 / 100.0); put("weak", now % 1000 / 100.0) })
        }

        fun remove() {
            later(buildJsonObject { put("t", "bye"); put("why", "removed") })
            runCatching { server.sending.execute { runCatching { socket.close() } } }
        }

        private fun later(message: JsonObject) { runCatching { server.sending.execute { runCatching { send(message) } } } }
        private fun main(work: () -> Unit) { KestrelApp.scope.launch(Dispatchers.Main) { work() } }

        fun send(message: JsonObject) = frame(1, message.toString().toByteArray())

        private fun frame(kind: Int, data: ByteArray) {
            val size = if (data.size < 126) byteArrayOf(data.size.toByte()) else byteArrayOf(126, (data.size shr 8).toByte(), data.size.toByte())
            synchronized(socket) { socket.getOutputStream().run { write(byteArrayOf((0x80 or kind).toByte()) + size + data); flush() } }
        }

        /** The next message, or null when the phone has closed or said something this doesn't understand. */
        private fun read(): JsonObject? {
            var whole = ByteArray(0)
            while (true) {
                val first = input.read()
                if (first < 0) return null
                val second = input.readUnsignedByte()
                val size = when (val short = second and 127) { 126 -> input.readUnsignedShort(); 127 -> return null; else -> short }
                // Everything a phone sends is masked, and small.
                if ((second and 128) == 0 || whole.size + size > 4096) return null
                val mask = ByteArray(4).also { input.readFully(it) }
                val data = ByteArray(size).also { input.readFully(it) }
                for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
                when (first and 15) {
                    0, 1 -> whole += data
                    9 -> { frame(10, data); continue }
                    10 -> continue
                    else -> return null
                }
                if ((first and 128) != 0) return runCatching { Json.parseToJsonElement(whole.decodeToString()).jsonObject }.getOrNull()
            }
        }

        private fun JsonObject.word(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.real(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.toFloat()
        private fun JsonObject.reals(key: String): FloatArray? = (this[key] as? kotlinx.serialization.json.JsonArray)?.takeIf { it.size == 3 }
            ?.map { (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite)?.toFloat() ?: return null }?.toFloatArray()
        private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull?.toInt()?.coerceIn(-32768, 32767) ?: 0
    }

    private val AXES = listOf("b", "lx", "ly", "rx", "ry", "lt", "rt")

    // ---- What it holds --------------------------------------------------------------------------------------------

    /** Turns what a phone holds into a controller's buttons: the game's while one is played, the menus' otherwise. Main thread. */
    private class Hands {
        private var before = 0
        /** Pressed in the menus and not let go since: not meant for the game that has started. */
        private var stale = 0
        private var repeating: Job? = null

        fun hold(id: Int, pad: IntArray) {
            var now = pad[0] and 0x7FFF
            val game = screen?.inGame == true
            // In the menus the left stick is the d-pad.
            if (!game) {
                if (pad[1] < -19000) now = now or LEFT
                if (pad[1] > 19000) now = now or RIGHT
                if (pad[2] < -19000) now = now or UP
                if (pad[2] > 19000) now = now or DOWN
            }
            val pressed = now and before.inv()
            val freed = before and now.inv()
            before = now
            if (game) {
                repeating?.cancel()
                stale = stale and now
                if ((pressed and GUIDE) != 0) return Session.pause()
                val fresh = now and stale.inv()
                var buttons = 0
                for ((bit, button) in buttonsOf) if ((fresh and bit) != 0) buttons = buttons or button
                if (pad[5] > 16384) buttons = buttons or Pad.L2
                if (pad[6] > 16384) buttons = buttons or Pad.R2
                Pads.phone(id, buttons, intArrayOf(steady(pad[1]), steady(pad[2]), steady(pad[3]), steady(pad[4])))
            } else {
                stale = now
                for ((bit, key) in keysOf) {
                    if ((freed and bit) != 0) {
                        if ((bit and ARROWS) != 0) repeating?.cancel()
                        screen?.phoneKey(id, key, false, 0)
                    }
                    if ((pressed and bit) != 0) {
                        screen?.phoneKey(id, key, true, 0)
                        if ((bit and ARROWS) != 0) repeat(id, key)
                    }
                }
            }
        }

        /** An arrow kept pressed goes on moving, as on a controller. */
        private fun repeat(id: Int, key: Int) {
            repeating?.cancel()
            repeating = KestrelApp.scope.launch {
                delay(420)
                var count = 1
                while (screen?.inGame == false) { screen?.phoneKey(id, key, true, count++); delay(110) }
            }
        }

        fun drop(id: Int) { hold(id, IntArray(AXES.size)); repeating?.cancel() }

        private fun steady(value: Int) = if (value in -2600..2600) 0 else value
    }

    private const val GUIDE = 1 shl 5
    private const val UP = 1 shl 11
    private const val DOWN = 1 shl 12
    private const val LEFT = 1 shl 13
    private const val RIGHT = 1 shl 14
    private const val ARROWS = UP or DOWN or LEFT or RIGHT

    /** The protocol's bits, by position, as libretro's buttons and as Android's. */
    private val buttonsOf = listOf((1 shl 0) to Pad.B, (1 shl 1) to Pad.A, (1 shl 2) to Pad.Y, (1 shl 3) to Pad.X, (1 shl 4) to Pad.SELECT, (1 shl 6) to Pad.START,
        (1 shl 7) to Pad.L3, (1 shl 8) to Pad.R3, (1 shl 9) to Pad.L, (1 shl 10) to Pad.R, UP to Pad.UP, DOWN to Pad.DOWN, LEFT to Pad.LEFT, RIGHT to Pad.RIGHT)
    private val keysOf = listOf((1 shl 0) to KeyEvent.KEYCODE_BUTTON_A, (1 shl 1) to KeyEvent.KEYCODE_BUTTON_B, (1 shl 2) to KeyEvent.KEYCODE_BUTTON_X,
        (1 shl 3) to KeyEvent.KEYCODE_BUTTON_Y, (1 shl 4) to KeyEvent.KEYCODE_BUTTON_SELECT, GUIDE to KeyEvent.KEYCODE_BUTTON_MODE, (1 shl 6) to KeyEvent.KEYCODE_BUTTON_START,
        (1 shl 7) to KeyEvent.KEYCODE_BUTTON_THUMBL, (1 shl 8) to KeyEvent.KEYCODE_BUTTON_THUMBR, (1 shl 9) to KeyEvent.KEYCODE_BUTTON_L1, (1 shl 10) to KeyEvent.KEYCODE_BUTTON_R1,
        UP to KeyEvent.KEYCODE_DPAD_UP, DOWN to KeyEvent.KEYCODE_DPAD_DOWN, LEFT to KeyEvent.KEYCODE_DPAD_LEFT, RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT)
}
