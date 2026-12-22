package com.samgoldsteinm.kestrellab.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.sync.WifiServer.Companion.bytes
import com.samgoldsteinm.kestrellab.sync.WifiServer.Companion.text
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Kestrel Lab on the player's PC, reached over their Wi-Fi as the iPhone reaches it (Texel/Sync/WifiSyncStorage.swift;
 * docs/wifi-sync.md of the Windows app). Every request is signed with the key from pairing; the PC signs its lists and small
 * files back, and every other file is checked by the hash in its name, as everywhere else. The key is never logged.
 */
class PcStore(private var host: String, private val pc: String, private val phone: String, private val key: ByteArray) : Store {
    /** The PC's address can change: it is looked for again by name. */
    fun reach(): String {
        if (PcSync.hello(host) == null) {
            val found = PcSync.browse().firstOrNull { it.first == pc } ?: throw SyncProblem("Your PC isn't reachable. Open Kestrel Lab on the PC, turn on Wi-Fi sync, and use the same Wi-Fi network." + PcSync.away())
            host = found.second
        }
        return host
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()

    private class Reply(val status: Int, val body: ByteArray, val sign: String?)

    private fun request(method: String, target: String, bodyHash: String, body: ((java.io.OutputStream) -> Unit)?, length: Long, into: File? = null): Reply {
        val time = (System.currentTimeMillis() / 1000).toString()
        val connection = URL(PcSync.base(host) + target).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 60_000
            connection.requestMethod = method
            connection.setRequestProperty("X-Kestrel-Phone", phone)
            connection.setRequestProperty("X-Kestrel-Time", time)
            connection.setRequestProperty("X-Kestrel-Sign", WifiServer.sign(key, "$method\n$target\n$time\n$bodyHash").text())
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (body != null || method == "PUT" || method == "POST" || method == "DELETE") {
                if (method != "DELETE") {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(length)
                    connection.outputStream.use { out -> body?.invoke(out) }
                }
            }
            val status = connection.responseCode
            val sign = connection.getHeaderField("X-Kestrel-Sign")
            if (status != 200) {
                runCatching { connection.errorStream?.close() }
                when (status) {
                    401, 403 -> throw SyncProblem("Your PC no longer knows this device. Pair it again in Cloud Sync.")
                    404 -> throw IOException("not on the PC")
                    else -> throw SyncProblem("Your PC couldn't complete the sync. Try again.")
                }
            }
            if (into != null) {
                connection.inputStream.use { input -> into.outputStream().use { input.copyTo(it, 1 shl 18) } }
                return Reply(status, ByteArray(0), sign)
            }
            return Reply(status, connection.inputStream.use { it.readBytes() }, sign)
        } catch (error: java.net.SocketTimeoutException) {
            throw SyncProblem("Your PC didn't answer. Check that Kestrel Lab is open on the PC with Wi-Fi sync on, then sync again.")
        } catch (error: java.net.ConnectException) {
            throw SyncProblem("The connection to your PC was lost. Check that both are on the same Wi-Fi, then sync again.")
        } finally {
            connection.disconnect()
        }
    }

    private val empty = sha(ByteArray(0))

    /** A list or small file must be signed by the PC, so nothing else on the network can hand this device another one. */
    private fun verify(reply: Reply) {
        val genuine = reply.sign?.let { runCatching { it.bytes() }.getOrNull() }
            ?.let { MessageDigest.isEqual(it, WifiServer.sign(key, "${reply.status}\n${sha(reply.body)}")) } == true
        if (!genuine) throw SyncProblem("An answer from your PC wasn't signed. Pair this device again.")
    }

    override fun names(): Collection<String> {
        reach()
        val reply = request("GET", "/list", empty, null, 0)
        verify(reply)
        return Json.parseToJsonElement(reply.body.decodeToString()).jsonArray.map { it.jsonPrimitive.content }
            .filter { name -> name.split('/').none { it.startsWith(".") } }
    }

    override fun text(name: String): String? {
        val reply = try { request("GET", "/file?name=" + PcSync.encode(name), empty, null, 0) } catch (_: IOException) { return null }
        verify(reply)
        return reply.body.decodeToString()
    }

    override fun open(name: String): InputStream {
        val copy = File(KestrelApp.context.cacheDir, "sync-fetch-" + UUID.randomUUID())
        request("GET", "/file?name=" + PcSync.encode(name), empty, null, 0, into = copy)
        return object : FileInputStream(copy) { override fun close() { super.close(); copy.delete() } }
    }

    override fun write(name: String, text: String) {
        val bytes = text.toByteArray()
        request("PUT", "/file?name=" + PcSync.encode(name), sha(bytes), { it.write(bytes) }, bytes.size.toLong())
    }

    override fun upload(name: String, file: File, at: (Long) -> Unit) {
        val hash = fingerprint(file.inputStream()).hash
        request("PUT", "/file?name=" + PcSync.encode(name), hash, { out -> file.inputStream().use { it.copyCounting(out, at) } }, file.length())
    }

    override fun delete(name: String) {
        runCatching { request("DELETE", "/file?name=" + PcSync.encode(name), empty, null, 0) }.onFailure { if (it is SyncProblem) throw it }
    }

    override fun room(): Long? = null
}

/** Finding and pairing with a PC, as the iPhone does. */
object PcSync {
    /** What to say after "couldn't be reached" where a VPN takes this app's connections: it often hides the Wi-Fi's own devices. */
    fun away() = if (Share.vpn()) " A VPN is on here: turn it off, or leave Kestrel Lab out of it in the VPN's own settings." else ""

    private const val TYPE = "_kestrelsync._tcp"

    fun base(host: String) = if (':' in host && !host.startsWith("[")) "http://[$host]:${WifiServer.PORT}" else "http://$host:${WifiServer.PORT}"

    /** Only unreserved characters stay as they are, so the signed target is exactly what is sent. */
    fun encode(value: String): String = buildString {
        for (byte in value.toByteArray()) {
            val c = byte.toInt() and 255
            if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code) append(c.toChar())
            else append('%').append("%02X".format(c))
        }
    }

    /** The PC's name, if Kestrel Lab answers at this address. */
    fun hello(host: String): String? = runCatching {
        val connection = URL(base(host) + "/hello").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            if (connection.responseCode != 200) return null
            Json.parseToJsonElement(connection.inputStream.use { String(it.readBytes()) }).jsonObject["name"]?.jsonPrimitive?.content
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    /** PCs with Wi-Fi sync on, found on the network for a few seconds: their names and addresses. This device's own is left out. */
    fun browse(seconds: Long = 4): List<Pair<String, String>> {
        val nsd = KestrelApp.context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val services = java.util.Collections.synchronizedList(mutableListOf<NsdServiceInfo>())
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, error: Int) {}
            override fun onStopDiscoveryFailed(type: String, error: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) { services += info }
            override fun onServiceLost(info: NsdServiceInfo) {}
        }
        runCatching { nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { return emptyList() }
        Thread.sleep(seconds * 1000)
        runCatching { nsd.stopServiceDiscovery(listener) }
        val own = Share.deviceName
        val found = mutableListOf<Pair<String, String>>()
        for (service in services.toList().distinctBy { it.serviceName }) {
            if (service.serviceName == own) continue
            val done = CountDownLatch(1)
            var address: String? = null
            @Suppress("DEPRECATION")
            runCatching {
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, error: Int) { done.countDown() }
                    override fun onServiceResolved(info: NsdServiceInfo) { address = info.host?.hostAddress; done.countDown() }
                })
            }.onFailure { done.countDown() }
            done.await(4, TimeUnit.SECONDS)
            address?.let { found += service.serviceName to it.substringBefore('%') }
        }
        return found.sortedBy { it.first.lowercase() }
    }

    class Paired(val pc: String, val phone: String, val key: ByteArray)

    /**
     * Exchanges the code the PC shows for this device's key. The code never travels: this device proves it knows it, and the PC
     * seals the key with it (docs/wifi-sync.md, Pairing).
     */
    fun pair(host: String, typed: String, name: String): Paired {
        val code = typed.uppercase().filter { !it.isWhitespace() && it != '-' }
        val phone = UUID.randomUUID().toString().uppercase()
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val codeKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 200_000, 256)).encoded
        val proof = WifiServer.sign(codeKey, "pair\n$phone\n${salt.text()}")
        val body = buildJsonObject {
            put("phone", JsonPrimitive(phone))
            put("name", JsonPrimitive(name))
            put("salt", JsonPrimitive(salt.text()))
            put("proof", JsonPrimitive(proof.text()))
        }.toString().toByteArray()
        val connection = runCatching { URL(base(host) + "/pair").openConnection() as HttpURLConnection }.getOrNull() ?: throw SyncProblem("That address isn't valid.")
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            when (connection.responseCode) {
                200 -> {}
                403 -> throw SyncProblem("That code isn't right. Check the code on your PC.")
                410 -> throw SyncProblem("The code has expired. Show a new one on your PC.")
                else -> throw SyncProblem("Your PC couldn't pair. Try again.")
            }
            val answer = Json.parseToJsonElement(connection.inputStream.use { String(it.readBytes()) }).jsonObject
            fun field(name: String) = answer[name]?.jsonPrimitive?.content?.bytes() ?: throw SyncProblem("Your PC sent an answer Kestrel Lab can't read.")
            val key = Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(codeKey, "AES"), GCMParameterSpec(128, field("nonce")))
                updateAAD(phone.toByteArray())
                doFinal(field("key") + field("tag"))
            }
            return Paired(answer["pc"]?.jsonPrimitive?.content ?: "PC", phone, key)
        } catch (error: java.net.ConnectException) {
            throw SyncProblem("Your PC isn't reachable at that address. Check that Kestrel Lab is open there with Wi-Fi sync on." + away())
        } catch (error: java.net.SocketTimeoutException) {
            throw SyncProblem("Your PC didn't answer. Check the address, and that both are on the same Wi-Fi." + away())
        } finally {
            connection.disconnect()
        }
    }
}
