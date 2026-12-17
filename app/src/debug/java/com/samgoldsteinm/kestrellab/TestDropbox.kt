package com.samgoldsteinm.kestrellab

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * A stand-in for Dropbox, for the self-test: its sign-in (PKCE), and an app folder kept the way the iPhone's Dropbox sync
 * keeps it, one flat collection with "/" as "∕". It shares no code with the app, and fails now and then as the real one
 * can. The real one needs a player's account, so it isn't tried here.
 */
object TestDropbox {
    const val KEY = "testkey123"
    const val CODE = "a-code-from-dropbox"
    private const val REFRESH = "lasting-pass"
    private var access = "pass-1"
    private var server: ServerSocket? = null
    /** By stored name, without the leading "/". */
    val files = ConcurrentHashMap<String, ByteArray>()
    val refused = AtomicInteger()
    val busy = AtomicInteger()
    val pages = AtomicInteger()
    val badHeaders = AtomicInteger()
    /** The challenge the sign-in page was given. */
    @Volatile var challenge: String? = null

    fun path(stored: String) = stored.replace("∕", "/")
    fun stored(path: String) = path.replace("/", "∕")
    fun file(path: String) = files[stored(path)]
    fun put(path: String, data: ByteArray) { files[stored(path)] = data }
    fun names() = files.keys.map(::path).sorted()

    fun start(): String {
        val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        server = socket
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val one = runCatching { socket.accept() }.getOrNull() ?: continue
                thread(isDaemon = true) { one.use { runCatching { answer(it) } } }
            }
        }
        return "http://127.0.0.1:${socket.localPort}"
    }
    fun stop() { server?.close(); files.clear() }

    /** The pass runs out: the next request is refused once, and a new one is asked for. */
    fun expire() { access = "pass-" + System.nanoTime() }

    private fun line(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("UTF-8")
    }

    private fun answer(socket: Socket) {
        val input = socket.getInputStream()
        val lines = generateSequence { line(input) }.takeWhile { it.isNotEmpty() }.toList()
        val (_, target) = lines.first().split(' ')
        fun header(name: String) = lines.firstOrNull { it.startsWith("$name:", true) }?.substringAfter(':')?.trim()
        val length = header("Content-Length")?.toInt() ?: 0
        val body = ByteArray(length).also { var at = 0; while (at < length) { val n = input.read(it, at, length - at); if (n < 0) break; at += n } }
        fun reply(status: Int, data: ByteArray) = socket.getOutputStream().run {
            write("HTTP/1.1 $status X\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(data)
            flush()
        }
        fun json(status: Int, value: JSONObject) = reply(status, value.toString().toByteArray())
        if (target == "/oauth2/token") {
            val form = String(body).split('&').associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            if (form["client_id"] != KEY) return json(400, JSONObject(mapOf("error" to "invalid_client")))
            return when (form["grant_type"]) {
                "authorization_code" -> {
                    val made = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(form["code_verifier"].orEmpty().toByteArray()))
                    if (form["code"] != CODE || made != challenge || form["redirect_uri"] != "db-$KEY://2/token") json(400, JSONObject(mapOf("error" to "invalid_grant")))
                    else json(200, JSONObject(mapOf("access_token" to access, "refresh_token" to REFRESH, "expires_in" to 14400, "token_type" to "bearer")))
                }
                "refresh_token" -> if (form["refresh_token"] == REFRESH) json(200, JSONObject(mapOf("access_token" to access, "expires_in" to 14400)))
                    else json(400, JSONObject(mapOf("error" to "invalid_grant")))
                else -> json(400, JSONObject(mapOf("error" to "unsupported_grant_type")))
            }
        }
        if (header("Authorization") != "Bearer $access") {
            refused.incrementAndGet()
            return json(401, JSONObject(mapOf("error_summary" to "expired_access_token/")))
        }
        val arg = header("Dropbox-API-Arg")
        // Dropbox turns away a header with letters past ASCII.
        if (arg != null && arg.any { it.code > 0x7e }) { badHeaders.incrementAndGet(); return json(400, JSONObject(mapOf("error_summary" to "bad header"))) }
        fun name(of: JSONObject) = of.getString("path").removePrefix("/")
        when (target) {
            "/2/files/list_folder", "/2/files/list_folder/continue" -> {
                // Asked for patience once, as a busy service does.
                if (busy.getAndIncrement() == 0) return reply(429, ByteArray(0))
                pages.incrementAndGet()
                val from = if (target.endsWith("continue")) JSONObject(String(body)).getString("cursor").toInt() else 0
                val all = files.keys.sorted()
                val some = all.drop(from).take(5).map { JSONObject(mapOf(".tag" to "file", "name" to it, "path_lower" to "/" + it.lowercase(), "rev" to "0123abcd", "size" to files[it]!!.size)) }
                val more = from + 5 < all.size
                return json(200, JSONObject(mapOf("entries" to JSONArray(some), "has_more" to more, "cursor" to "${from + 5}")))
            }
            "/2/files/download" -> {
                val data = files[name(JSONObject(arg!!))] ?: return json(409, JSONObject(mapOf("error_summary" to "path/not_found/")))
                return reply(200, data)
            }
            "/2/files/upload" -> {
                val args = JSONObject(arg!!)
                if (args.optJSONObject("mode") == null && args.optString("mode") != "overwrite") return json(400, JSONObject())
                files[name(args)] = body
                return json(200, JSONObject(mapOf("name" to name(args), "rev" to "0123abcd", "size" to body.size)))
            }
            "/2/files/delete_v2" -> {
                val gone = files.remove(name(JSONObject(String(body)))) ?: return json(409, JSONObject(mapOf("error_summary" to "path_lookup/not_found/")))
                return json(200, JSONObject(mapOf("metadata" to JSONObject(mapOf("size" to gone.size)))))
            }
        }
        json(404, JSONObject())
    }
}
