package com.samgoldsteinm.kestrellab.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Base64
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Semaphore
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The sync folder, served to the player's paired iPhones on the home network. To the iPhone this is what Kestrel Lab on a PC
 * is, so it needs nothing new: found by Bonjour, paired once with a code shown here, and every request after that signed with
 * the key the pairing made (docs/wifi-sync.md of the Windows app).
 */
class WifiServer(private val context: Context, private val root: File, name: String) {
    /** What the iPhone finds this device by. Android changes it when another device has the same one. */
    @Volatile private var name = name

    private val socket = ServerSocket()
    private val room = Semaphore(12)
    private var announced: NsdManager.RegistrationListener? = null
    private val open = mutableSetOf<Socket>()

    // ---- While something is on its way ----------------------------------------------------------------------------

    /** Without it the Wi-Fi sleeps between packets. From Android 14 the older kind is only another name for the newer one. */
    @Suppress("DEPRECATION")
    private val awake = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
        .createWifiLock(if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "kestrel:sync").apply { setReferenceCounted(false) }
    private val traffic = Any()
    private var active = 0
    private var began = 0L
    private var last = 0L
    private var moved = 0L
    /** Nanoseconds the uploads spent waiting for the network, and checking and writing what came. */
    private var waited = 0L
    private var wrote = 0L
    private var closed = false

    private fun <T> busy(work: () -> T): T {
        synchronized(traffic) {
            active++
            if (began == 0L && !closed) {
                began = System.nanoTime()
                last = began
                moved = 0
                waited = 0
                wrote = 0
                runCatching { awake.acquire() }.onFailure { Log.w(TAG, "no Wi-Fi lock", it) }
                Share.moving = true
                thread(name = "wifi-sync-idle") { do Thread.sleep(1000) while (!rested()) }
            }
        }
        try { return work() } finally { synchronized(traffic) { active--; last = System.nanoTime() } }
    }

    private fun count(bytes: Long, waiting: Long = 0, writing: Long = 0) = synchronized(traffic) { moved += bytes; waited += waiting; wrote += writing }

    /** "5 GHz, linked at 866 Mbps": what the Wi-Fi itself could do at the moment. */
    @Suppress("DEPRECATION")
    private fun link(): String? = runCatching {
        val info = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo
        val band = when (info.frequency) { in 2400..2500 -> "2.4 GHz"; in 4900..5900 -> "5 GHz"; in 5901..7200 -> "6 GHz"; else -> return@runCatching null }
        if (info.linkSpeed > 0) "$band, linked at ${info.linkSpeed} Mbps" else band
    }.getOrNull()

    /** Ten quiet seconds end it: an iPhone reads its own files in between. */
    private fun rested(): Boolean = synchronized(traffic) {
        if (!closed && (active > 0 || System.nanoTime() - last < 10_000_000_000)) return false
        val seconds = (last - began) / 1e9
        if (moved > 1_000_000 && seconds > 0) {
            val wifi = link()
            Log.i(TAG, "%d bytes in %.1f s, %.1f MB/s; waiting %.1f s, writing %.1f s; %s".format(moved, seconds, moved / 1e6 / seconds, waited / 1e9, wrote / 1e9, wifi))
            Share.moved(Moved(moved, seconds, if (waited + wrote == 0L) null else waited.toDouble() / (waited + wrote), wifi))
        }
        began = 0
        runCatching { awake.release() }
        Share.moving = false
        true
    }

    init {
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(PORT))
        root.mkdirs()
        // Whatever an interrupted upload left behind.
        root.listFiles { file -> file.name.startsWith(".upload-") && System.currentTimeMillis() - file.lastModified() > 3_600_000 }?.forEach { it.delete() }
        thread(name = "wifi-sync") { accept() }
        announce()
    }

    fun stop() {
        runCatching { socket.close() }
        synchronized(traffic) { closed = true }
        synchronized(open) { open.forEach { runCatching { it.close() } } }
        announced?.let { runCatching { nsd.unregisterService(it) } }
    }

    private val nsd get() = context.getSystemService(Context.NSD_SERVICE) as NsdManager

    private fun announce() {
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) { info.serviceName?.let { name = it } }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) { Log.w(TAG, "not announced: $error") }
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) {}
        }
        runCatching {
            nsd.registerService(NsdServiceInfo().apply { serviceName = name; serviceType = "_kestrelsync._tcp"; port = PORT }, NsdManager.PROTOCOL_DNS_SD, listener)
            announced = listener
        }.onFailure { Log.w(TAG, "not announced", it) }
    }

    private fun accept() {
        while (true) {
            val client = try { socket.accept() } catch (_: IOException) { return }
            if (!room.tryAcquire()) { runCatching { client.close() }; continue }
            synchronized(open) { open += client }
            thread(name = "wifi-sync-client") {
                try {
                    client.tcpNoDelay = true
                    client.soTimeout = 60_000
                    val input = BufferedInputStream(client.getInputStream(), 1 shl 16)
                    while (true) {
                        val request = Request.read(input) ?: break
                        // An open iPhone asks this every 10 seconds, which mustn't hold the Wi-Fi awake or count as a transfer.
                        if (request.method == "GET" && request.path == "/hello") answer(request, input, client.getOutputStream())
                        else busy { answer(request, input, client.getOutputStream()) }
                    }
                } catch (_: IOException) {
                } catch (error: Exception) {
                    Log.w(TAG, "a request failed", error)
                } finally {
                    runCatching { client.close() }
                    synchronized(open) { open -= client }
                    room.release()
                }
            }
        }
    }

    private class Request(val method: String, val target: String, val headers: Map<String, String>) {
        val path = target.substringBefore('?')
        val length = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0

        fun query(name: String): String? = target.substringAfter('?', "").split('&').firstOrNull { it.startsWith("$name=") }
            // "+" is itself here: the iPhone writes spaces as %20.
            ?.let { URLDecoder.decode(it.substringAfter('=').replace("+", "%2B"), "UTF-8") }

        companion object {
            fun read(input: InputStream): Request? {
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) {
                    val next = input.read()
                    if (next < 0) return null
                    head.append(next.toChar())
                    if (head.length > 16_384) throw IOException("request too long")
                }
                val lines = head.split("\r\n").filter { it.isNotEmpty() }
                val first = lines.firstOrNull()?.split(' ') ?: throw IOException("no request")
                if (first.size < 3) throw IOException("bad request")
                return Request(first[0], first[1], lines.drop(1).filter { ':' in it }
                    .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() })
            }
        }
    }

    private fun answer(request: Request, input: InputStream, output: OutputStream) {
        fun reply(status: Int, body: ByteArray = ByteArray(0), key: ByteArray? = null) {
            val sign = key?.let { "X-Kestrel-Sign: ${sign(it, "$status\n${sha(body).hex()}").text()}\r\n" }.orEmpty()
            output.write("HTTP/1.1 $status ${if (status == 200) "OK" else "Error"}\r\nContent-Length: ${body.size}\r\nContent-Type: application/octet-stream\r\n$sign\r\n".toByteArray())
            output.write(body)
            output.flush()
        }
        /** A refusal with the body still on its way: nothing after it can be understood, so the connection ends. */
        fun refuse(status: Int): Nothing { reply(status); throw IOException("refused") }

        if (request.method == "GET" && request.path == "/hello")
            return reply(200, buildJsonObject { put("name", name); put("format", Catalog.FORMAT); put("changed", Share.changed) }.toString().toByteArray())
        if (request.method == "POST" && request.path == "/pair") return pair(request, input, ::reply)
        val phone = Share.phones.firstOrNull { it.id == request.headers["x-kestrel-phone"] } ?: refuse(401)
        val key = phone.key.bytes()
        // Uploads come in pieces of 32 MB; a list is much smaller. Nothing sent here needs more.
        if (request.length > 2 * Blob.PART) refuse(413)
        if (request.length > 0 && request.length > root.usableSpace - (64L shl 20)) refuse(507)

        var staged: File? = null
        try {
            var body = sha(ByteArray(0))
            if (request.length > 0) {
                val file = File(root, ".upload-" + UUID.randomUUID()).also { staged = it }
                val hash = MessageDigest.getInstance("SHA-256")
                var at = System.nanoTime()
                var waiting = 0L
                var writing = 0L
                file.outputStream().use { out ->
                    val buffer = ByteArray(1 shl 18)
                    var left = request.length
                    while (left > 0) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                        if (read < 0) throw IOException("the upload stopped")
                        val came = System.nanoTime()
                        waiting += came - at
                        hash.update(buffer, 0, read)
                        out.write(buffer, 0, read)
                        left -= read
                        at = System.nanoTime()
                        writing += at - came
                    }
                }
                body = hash.digest()
                count(request.length, waiting, writing)
                if (request.length > 1_000_000) Log.i(TAG, "received %d bytes at %.1f MB/s; waiting %.1f s, writing %.1f s"
                    .format(request.length, request.length * 1e3 / (waiting + writing).coerceAtLeast(1), waiting / 1e9, writing / 1e9))
            }
            if (!genuine(request, key, body)) return reply(403)
            request.headers["x-kestrel-progress"]?.let { Share.heard(phone, runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault("").take(200)) }
            val file = Layout.inside(root, request.query("name"))
            val path = file?.relativeTo(root)?.path.orEmpty()
            when ("${request.method} ${request.path}") {
                "GET /list" -> reply(200, JsonArray(names().map { JsonPrimitive(it) }).toString().toByteArray(), key)
                "GET /file" -> when {
                    file != null && file.isFile && file.extension.lowercase() in setOf("json", "txt") -> reply(200, file.readBytes(), key)
                    else -> {
                        val piece = Share.piece(path)
                        if (piece == null) reply(404) else piece.open().use {
                            output.write("HTTP/1.1 200 OK\r\nContent-Length: ${piece.size}\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
                            it.copyTo(output, 1 shl 18)
                            output.flush()
                            count(piece.size)
                        }
                    }
                }
                "PUT /file" -> {
                    if (file == null) return reply(400)
                    file.parentFile?.mkdirs()
                    val from = staged
                    if (from == null) file.writeBytes(ByteArray(0)) else if (!from.renameTo(file)) throw IOException("the upload couldn't be kept")
                    reply(200, key = key)
                    if (file.name == "catalog.json") Share.phoneSynced(phone)
                }
                "DELETE /file" -> {
                    if (file?.name == "catalog.json") Share.listRemoved(file.parentFile?.name.orEmpty().substringAfterLast(" [", "").substringBefore(']'))
                    if (file?.isFile == true) file.delete() else Share.unlink(path)
                    reply(200, key = key)
                }
                "POST /move" -> {
                    val to = Layout.inside(root, request.query("to"))
                    if (file == null || to == null) return reply(400)
                    if (file.isFile) {
                        to.parentFile?.mkdirs()
                        // The name carries the hash, so a file already there is the same file.
                        if (to.exists()) file.delete() else file.renameTo(to)
                    } else Share.relink(path, to.relativeTo(root).path)
                    reply(200, key = key)
                }
                else -> reply(404)
            }
        } finally {
            staged?.delete()
        }
    }

    private fun names() = (root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }
        .map { it.relativeTo(root).path } + Share.linked()).distinct().toList()

    private fun genuine(request: Request, key: ByteArray, body: ByteArray): Boolean {
        val time = request.headers["x-kestrel-time"] ?: return false
        // An old request sent again is refused.
        if (abs(System.currentTimeMillis() / 1000 - (time.toLongOrNull() ?: return false)) > 600) return false
        val sign = runCatching { request.headers["x-kestrel-sign"]?.bytes() }.getOrNull() ?: return false
        return MessageDigest.isEqual(sign, sign(key, "${request.method}\n${request.target}\n$time\n${body.hex()}"))
    }

    /**
     * The phone proves it knows the code without sending it, and gets a new key sealed with it: someone listening learns
     * neither. Five wrong tries, or five minutes, and the code is void.
     */
    private fun pair(request: Request, input: InputStream, reply: (Int, ByteArray, ByteArray?) -> Unit) {
        val none = ByteArray(0)
        if (request.length !in 1..4096) { reply(400, none, null); throw IOException("refused") }
        val body = ByteArray(request.length.toInt())
        var at = 0
        while (at < body.size) { val read = input.read(body, at, body.size - at); if (read < 0) return; at += read }
        // One at a time: several connections guessing at once would each count as the first.
        synchronized(this) {
            val code = Share.liveCode() ?: return reply(410, none, null)
            runCatching {
                val json = Json.parseToJsonElement(body.decodeToString()).jsonObject
                fun text(name: String) = json.getValue(name).jsonPrimitive.content
                val phone = text("phone")
                UUID.fromString(phone)
                val salt = text("salt").bytes()
                require(salt.size == 16)
                val codeKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 200_000, 256)).encoded
                if (!MessageDigest.isEqual(text("proof").bytes(), sign(codeKey, "pair\n$phone\n${salt.text()}"))) {
                    Share.wrongCode()
                    return reply(403, none, null)
                }
                val key = ByteArray(32).also(SecureRandom()::nextBytes)
                val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
                val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(Cipher.ENCRYPT_MODE, SecretKeySpec(codeKey, "AES"), GCMParameterSpec(128, nonce))
                    updateAAD(phone.toByteArray())
                    doFinal(key)
                }
                Share.paired(Phone(phone, text("name").take(60).ifBlank { "iPhone" }, key.text()))
                reply(200, buildJsonObject {
                    put("pc", name)
                    put("nonce", nonce.text())
                    put("key", sealed.copyOf(32).text())
                    put("tag", sealed.copyOfRange(32, 48).text())
                }.toString().toByteArray(), null)
            }.onFailure { if (it is IOException) throw it else reply(400, none, null) }
        }
    }

    companion object {
        const val PORT = 52_757
        private const val TAG = "kestrel-wifi"
        private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        fun sign(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(text.toByteArray()) }
        fun ByteArray.text(): String = Base64.encodeToString(this, Base64.NO_WRAP)
        fun String.bytes(): ByteArray = Base64.decode(this, Base64.NO_WRAP)
    }
}
