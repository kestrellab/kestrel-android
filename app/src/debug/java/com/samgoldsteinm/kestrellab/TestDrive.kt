package com.samgoldsteinm.kestrellab

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * A stand-in for Google Drive, for the self-test: the files an iPhone put there, in folders that go by id, and the ways a real
 * service fails. It shares no code with the app. The real one needs a player's account, so it isn't tried here.
 */
object TestDrive {
    private const val ID = "3C2B1A0F-1111-4222-8333-444455556666"
    private const val SAVE = "9D8C7B6A-1111-4222-8333-444455556666"
    private const val PART = 32 shl 20
    const val PASS = "second"

    private class Entry(val id: String, val name: String, val parent: String, val data: ByteArray?)
    private val entries = mutableListOf<Entry>()
    private var server: ServerSocket? = null
    /** What it was asked for, and how often it let the app down. */
    val refused = AtomicInteger()
    val busy = AtomicInteger()
    val cut = AtomicInteger()
    val resumed = AtomicInteger()
    val pages = AtomicInteger()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun blob(data: ByteArray) = JSONObject(mapOf("hash" to sha(data), "size" to data.size))
    private fun keyOf(system: String, program: ByteArray) = sha(system.toByteArray() + 0 + sha(program).toByteArray() + 0)

    private fun folder(path: String): String {
        var at = "root"
        for (name in path.split('/').filter { it.isNotEmpty() }) {
            val known = entries.firstOrNull { it.parent == at && it.name == name && it.data == null }
            at = (known ?: Entry("folder${entries.size}", name, at, null).also { entries += it }).id
        }
        return at
    }
    private fun put(path: String, data: ByteArray) {
        val parent = folder("Kestrel Lab Sync/" + path.substringBeforeLast('/'))
        entries += Entry("file${entries.size}", path.substringAfterLast('/'), parent, data)
    }

    class Game(val title: String, val system: String, val program: ByteArray, val save: ByteArray?)

    /** Everything an iPhone leaves there when it syncs, with the list of it unless that is still on its way. */
    fun fill(games: List<Game>, files: Map<String, ByteArray>, list: Boolean) = synchronized(entries) {
        entries.clear()
        // Not in the sync folder, so not the app's to read.
        entries += Entry("other", "Devices", "root", null)
        entries += Entry("stranger", "catalog.json", "other", "not a list".toByteArray())
        for (game in games) {
            val path = "Games/${game.system}/${game.title} [${sha(game.program)}].gb"
            if (game.program.size <= PART) put(path, game.program)
            else for (at in game.program.indices step PART) put("$path.part-${at / PART}", game.program.copyOfRange(at, minOf(at + PART, game.program.size)))
            game.save?.let { put("Saves/${game.system}/${game.title}/Battery save - Drive iPhone - 2026-12-12 10.00 [${sha(it)}].sav", it) }
        }
        for ((name, data) in files) put("BIOS/${name.substringBeforeLast('.')} [${sha(data)}].${name.substringAfterLast('.')}", data)
        if (list) put("Devices/Drive iPhone [$ID]/catalog.json", catalog(games, files).toString().toByteArray())
    }

    private fun catalog(games: List<Game>, files: Map<String, ByteArray>): JSONObject {
        val entries = JSONObject()
        val saves = JSONObject()
        for (game in games) {
            val key = keyOf(game.system, game.program)
            val launch = "${game.title}.gb"
            entries.put(key, JSONObject(mapOf("title" to game.title, "system" to game.system, "launch" to launch, "files" to JSONObject(mapOf(launch to blob(game.program))))))
            val save = game.save ?: continue
            val revision = JSONObject(mapOf("id" to SAVE, "writer" to ID, "deviceName" to "Drive iPhone", "clock" to JSONArray(listOf(ID, 3)),
                "date" to 787_000_000.5, "files" to JSONObject(mapOf("sav" to blob(save)))))
            saves.put(key, JSONObject(mapOf("battery" to revision)))
        }
        val extras = JSONObject(mapOf("bios" to JSONObject(files.mapValues { blob(it.value) }), "manuals" to JSONObject(), "textures" to JSONObject()))
        return JSONObject(mapOf("format" to 2, "generation" to 5, "writer" to ID, "games" to entries, "saves" to saves, "extras" to extras))
    }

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
    fun stop() { server?.close() }

    private fun answer(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader()
        val lines = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
        val (method, target) = lines.first().split(' ')
        fun header(name: String) = lines.firstOrNull { it.startsWith("$name:", true) }?.substringAfter(':')?.trim()
        fun reply(status: Int, data: ByteArray, sent: Int = data.size) = socket.getOutputStream().run {
            write("HTTP/1.1 $status X\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(data, 0, sent)
            flush()
        }
        fun error(status: Int, reason: String) = reply(status, "{\"error\":{\"errors\":[{\"reason\":\"$reason\"}]}}".toByteArray())
        if (method != "GET") return error(405, "readOnly")
        if (header("Authorization") != "Bearer $PASS") {
            refused.incrementAndGet()
            return error(401, "authError")
        }
        val query = target.substringAfter('?', "").split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val path = target.substringBefore('?')
        if (path == "/drive/v3/files") {
            if (busy.getAndIncrement() == 0) return error(403, "userRateLimitExceeded")
            pages.incrementAndGet()
            val page = synchronized(entries) {
                val from = query["pageToken"]?.toInt() ?: 0
                val some = entries.drop(from).take(7).map { entry ->
                    val item = JSONObject(mapOf("id" to entry.id, "name" to entry.name, "parents" to JSONArray(listOf(entry.parent))))
                    item.put("mimeType", if (entry.data == null) "application/vnd.google-apps.folder" else "application/octet-stream")
                    entry.data?.let { item.put("size", it.size.toString()) }
                    item
                }
                JSONObject(mapOf("files" to JSONArray(some))).apply { if (from + 7 < entries.size) put("nextPageToken", "${from + 7}") }
            }
            return reply(200, page.toString().toByteArray())
        }
        val data = synchronized(entries) { entries.firstOrNull { path == "/drive/v3/files/${it.id}" } }?.data ?: return error(404, "notFound")
        val from = header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
        // A big file breaks off part of the way, once.
        if (from == null && data.size > 8 shl 20 && cut.getAndIncrement() == 0) return reply(200, data, 5 shl 20)
        if (from == null) return reply(200, data)
        resumed.incrementAndGet()
        reply(206, data.copyOfRange(from, data.size))
    }
}
