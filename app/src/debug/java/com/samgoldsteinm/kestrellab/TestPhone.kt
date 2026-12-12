package com.samgoldsteinm.kestrellab

import android.util.Base64
import java.io.BufferedInputStream
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * The iPhone's side of Wi-Fi sharing, for the self-test. It shares no code with the app: it follows WifiSyncStorage.swift
 * and SyncCatalog.swift, so a mistake in the app's reading of them isn't repeated here.
 */
object TestPhone {
    private const val ID = "1F0E5C1A-6A2B-4C3D-8E4F-5A6B7C8D9E0F"
    private var key = ByteArray(32)
    private var generation = 0
    /** The list it last sent. */
    private var last = JSONObject()

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun hmac(key: ByteArray, text: String) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(text.toByteArray()) }
    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

    private fun send(method: String, target: String, body: ByteArray = ByteArray(0), sign: Boolean = true, with: ByteArray = key): Pair<Int, ByteArray> =
        Socket("127.0.0.1", 52757).use { socket ->
            socket.soTimeout = 20_000
            val time = System.currentTimeMillis() / 1000
            val head = StringBuilder("$method $target HTTP/1.1\r\nHost: 127.0.0.1:52757\r\nContent-Length: ${body.size}\r\n")
            if (sign) head.append("X-Kestrel-Phone: $ID\r\nX-Kestrel-Time: $time\r\nX-Kestrel-Sign: ${b64(hmac(with, "$method\n$target\n$time\n${hex(sha(body))}"))}\r\n")
            socket.getOutputStream().run { write("$head\r\n".toByteArray()); write(body); flush() }
            val input = BufferedInputStream(socket.getInputStream())
            val reply = StringBuilder()
            while (!reply.endsWith("\r\n\r\n")) { val next = input.read(); check(next >= 0) { "no answer" }; reply.append(next.toChar()) }
            val lines = reply.split("\r\n")
            val status = lines[0].split(' ')[1].toInt()
            fun header(name: String) = lines.firstOrNull { it.startsWith("$name:", true) }?.substringAfter(':')?.trim()
            val length = header("Content-Length")!!.toInt()
            val data = ByteArray(length)
            var at = 0
            while (at < length) { val read = input.read(data, at, length - at); check(read > 0) { "cut short" }; at += read }
            if (status == 200 && (target == "/list" || target.endsWith(".json")))
                check(header("X-Kestrel-Sign") == b64(hmac(key, "200\n${hex(sha(data))}"))) { "the answer isn't signed" }
            status to data
        }

    /** Off the main thread, where Android allows no connection at all. */
    fun hello() = away { JSONObject(send("GET", "/hello", sign = false).second.decodeToString()).also { check(it.getInt("format") == 2) } }
    fun list() = send("GET", "/list")
    fun forged() = send("GET", "/list", with = ByteArray(32)).first
    fun put(name: String, data: ByteArray) = send("PUT", "/file?name=" + encode(name), data).first
    private fun get(name: String) = send("GET", "/file?name=" + encode(name)).also { check(it.first == 200) { "$name: ${it.first}" } }.second
    private fun names() = JSONArray(list().second.decodeToString()).let { all -> List(all.length()) { all.getString(it) } }

    fun pair(code: String): Int {
        val salt = ByteArray(16) { (it + 3).toByte() }
        val codeKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), salt, 200_000, 256)).encoded
        val body = JSONObject(mapOf("phone" to ID, "name" to "Test iPhone", "salt" to b64(salt), "proof" to b64(hmac(codeKey, "pair\n$ID\n${b64(salt)}"))))
        val (status, data) = send("POST", "/pair", body.toString().toByteArray(), sign = false)
        if (status != 200) return status
        val answer = JSONObject(data.decodeToString())
        fun part(name: String) = Base64.decode(answer.getString(name), Base64.NO_WRAP)
        key = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(codeKey, "AES"), GCMParameterSpec(128, part("nonce")))
            updateAAD(ID.toByteArray())
            doFinal(part("key") + part("tag"))
        }
        return status
    }

    private fun keyOf(system: String, program: ByteArray) = hex(sha(system.toByteArray() + 0 + hex(sha(program)).toByteArray() + 0))
    private fun blob(data: ByteArray) = JSONObject(mapOf("hash" to hex(sha(data)), "size" to data.size))

    /** Made-up bytes under real names: one this device lacks, one it has its own of, one for a console it doesn't play, and a set. */
    const val FIRMWARE = "Switch/bis/system/Contents/registered"
    /** A game of two files, for a console this version doesn't play. */
    private val disc = sortedMapOf("Disc Comet.bin" to ByteArray(4096) { 6 }, "Disc Comet.cue" to ByteArray(64) { 7 })
    val systemFiles = mapOf("bios.gg" to ByteArray(1024) { 1 }, "o2rom.bin" to ByteArray(1024) { 2 }, "pcsx2/bios/ps2.bin" to ByteArray(1024) { 3 },
        "$FIRMWARE/a.nca/00" to ByteArray(1024) { 4 }, "$FIRMWARE/b.nca/00" to ByteArray(1024) { 5 })

    /** A system file the other device lists, downloaded. */
    fun systemFile(name: String): ByteArray? = away {
        lists().firstNotNullOfOrNull { it.optJSONObject("extras")?.getJSONObject("bios")?.optJSONObject(name) }?.let(::fetch)
    }

    /** What an iPhone does when it syncs: the files first, then its list of them. */
    fun publish(title: String, system: String, launch: String, program: ByteArray, save: ByteArray, turn: Int, after: Boolean = false) {
        // Played on from the version the other device last listed, or without having seen it.
        val clock = JSONArray(listOf(ID, turn))
        if (after) lists().firstNotNullOf { it.getJSONObject("saves").optJSONObject(keyOf(system, program))?.optJSONObject("battery") }.getJSONArray("clock")
            .let { known -> for (i in 0 until known.length() step 2) if (known.getString(i) != ID) clock.put(known.get(i)).put(known.get(i + 1)) }

        put("Games/Game Boy/$title [${hex(sha(program))}].gb", program)
        put("Saves/Game Boy/$title/Battery save - Test iPhone - 2026-12-11 10.0$turn [${hex(sha(save))}].sav", save)
        for ((name, data) in systemFiles) {
            val file = name.substringAfterLast('/')
            val ending = if ('.' in file) "." + file.substringAfterLast('.') else ""
            put("BIOS/${name.removeSuffix(ending)} [${hex(sha(data))}]$ending", data)
        }
        for ((name, data) in disc) put("Games/PlayStation 2/Disc Comet [${hex(sha(data))}].${name.substringAfterLast('.')}", data)
        val discGame = JSONObject(mapOf("title" to "Disc Comet", "system" to "ps2", "launch" to "Disc Comet.cue", "files" to JSONObject(disc.mapValues { blob(it.value) })))
        val parts = listOf("ps2") + disc.flatMap { (name, data) -> listOf(name, if (name.endsWith(".cue")) "launch" else "file", hex(sha(data))) }
        val discKey = hex(sha(parts.fold(ByteArray(0)) { all, text -> all + text.toByteArray() + 0 }))
        val game = JSONObject(mapOf("title" to title, "system" to system, "launch" to launch, "files" to JSONObject(mapOf(launch to blob(program)))))
        val revision = JSONObject(mapOf("id" to UUID.randomUUID().toString().uppercase(), "writer" to ID, "deviceName" to "Test iPhone",
            "clock" to clock, "date" to 787_000_000.5 + turn, "files" to JSONObject(mapOf("sav" to blob(save)))))
        val list = JSONObject(mapOf("format" to 2, "generation" to ++generation, "writer" to ID, "games" to JSONObject(mapOf(keyOf(system, program) to game, discKey to discGame)),
            "saves" to JSONObject(mapOf(keyOf(system, program) to JSONObject(mapOf("battery" to revision)))),
            "extras" to JSONObject(mapOf("bios" to JSONObject(systemFiles.mapValues { blob(it.value) }), "manuals" to JSONObject(), "textures" to JSONObject()))))
        last = list
        check(put("Devices/Test iPhone [$ID]/catalog.json", list.toString().toByteArray()) == 200)
    }

    private const val PART = 32 shl 20
    /** A game as another phone would fetch it, piece by piece. */
    fun fetches(program: ByteArray) = away {
        val names = names().filter { "[${hex(sha(program))}]" in it }.sorted()
        names.size == (program.size - 1) / PART + 1 && names.withIndex().all { (index, name) ->
            hex(sha(get(name))) == hex(sha(program.copyOfRange(index * PART, minOf((index + 1) * PART, program.size))))
        }
    }

    /** A game the phone has. */
    class Has(val title: String, val system: String, val launch: String, val program: ByteArray) {
        val key = keyOf(system, program)
        val entry get() = JSONObject(mapOf("title" to title, "system" to system, "launch" to launch, "files" to JSONObject(mapOf(launch to blob(program)))))
    }

    /**
     * What a newer iPhone does (docs/sync-on-request.md): it says what it has and what it wants, and sends only what was
     * asked of it. `late` is a list of saves that hasn't arrived.
     */
    fun offer(games: List<Has>, files: Map<String, ByteArray>, sent: Boolean, wants: List<String> = emptyList(), saves: Map<Has, ByteArray> = emptyMap(), turn: Int = 1, late: Boolean = false, older: Boolean = false, sends: List<String> = emptyList()) {
        val list = JSONObject(last.toString())
        val number = ++generation
        val extras = JSONObject(mapOf("bios" to JSONObject(files.mapValues { blob(it.value) }), "manuals" to JSONObject(), "textures" to JSONObject()))
        if (sent) {
            for (game in games) {
                val path = "Games/Other/${game.title} [${hex(sha(game.program))}].${game.launch.substringAfterLast('.')}"
                if (game.program.size <= PART) put(path, game.program)
                else for (at in game.program.indices step PART) put("$path.part-${at / PART}", game.program.copyOfRange(at, minOf(at + PART, game.program.size)))
                list.getJSONObject("games").put(game.key, game.entry)
            }
            for ((name, data) in files) {
                put("BIOS/${name.substringBeforeLast('.')} [${hex(sha(data))}].${name.substringAfterLast('.')}", data)
                list.getJSONObject("extras").getJSONObject("bios").put(name, blob(data))
            }
        }
        fun small(vararg more: Pair<String, Any>) = JSONObject(mapOf("format" to 1, "generation" to number, "writer" to ID) + more).toString().toByteArray()
        val here = "Devices/Test iPhone [$ID]"
        for ((game, data) in saves) put("Saves/Other/${game.title}/Battery save - Test iPhone - 2026-12-12 10.0$turn [${hex(sha(data))}].sav", data)
        if (!late && saves.isNotEmpty()) put("$here/saves.json", small("saves" to JSONObject(saves.entries.associate { (game, data) ->
            game.key to JSONObject(mapOf("battery" to JSONObject(mapOf("id" to UUID.randomUUID().toString().uppercase(), "writer" to ID, "deviceName" to "Test iPhone",
                "clock" to JSONArray(listOf(ID, 100 + turn)), "date" to 787_100_000.5 + turn, "files" to JSONObject(mapOf("sav" to blob(data)))))))
        })))
        val held = games.filter { !sent } + saves.keys
        put("$here/offers.json", small("games" to JSONObject(held.associate { it.key to it.entry }), "extras" to if (sent) JSONObject(mapOf("bios" to JSONObject(), "manuals" to JSONObject(), "textures" to JSONObject())) else extras))
        put("$here/offers.json", JSONObject(get("$here/offers.json").decodeToString()).put("sends", JSONObject(mapOf("games" to JSONArray(sends), "bios" to JSONObject()))).toString().toByteArray())
        put("$here/wants.json", small("games" to JSONArray(wants), "bios" to JSONObject()))
        val numbers = JSONObject(mapOf("wants" to number, "offers" to number))
        if (saves.isNotEmpty()) numbers.put("saves", number)
        list.put("generation", number)
        if (!older) list.put("onRequest", numbers)
        if (sent) last = JSONObject(list.toString()).apply { remove("onRequest") }
        check(put("$here/catalog.json", list.toString().toByteArray()) == 200)
    }

    /** Another device, with an older version: its list has no small files and says nothing of them. */
    private const val OLDER = "2A1B3C4D-5E6F-4A7B-8C9D-0E1F2A3B4C5D"
    private const val OLDER_LIST = "Devices/Older iPhone [$OLDER]/catalog.json"
    fun olderJoins() = check(put(OLDER_LIST, JSONObject(mapOf("format" to 2, "generation" to 1, "writer" to OLDER, "games" to JSONObject(), "saves" to JSONObject())).toString().toByteArray()) == 200)
    fun olderLeaves() = check(send("DELETE", "/file?name=" + encode(OLDER_LIST)).first == 200)

    /** What the phone has counted for a game, and what this device says it has. */
    private const val PLAYS = "7C1D2E3F-4A5B-4C6D-8E7F-9A0B1C2D3E4F"
    fun plays(key: String, seconds: Int) = check(put("Devices/Test iPhone [$ID]/play-$PLAYS.json", JSONObject(mapOf("format" to 1, "device" to PLAYS,
        "games" to JSONObject(mapOf(key to JSONObject(mapOf("lastPlayed" to 787_000_000.25, "seconds" to seconds)))))).toString().toByteArray()) == 200)
    fun playsBadly() = check(put("Devices/Test iPhone [$ID]/play-$OLDER.json", "{\"format\":1".toByteArray()) == 200)
    fun played(key: String): Double? = away {
        names().filter { "/play-" in it && ID !in it }.map { JSONObject(get(it).decodeToString()) }.singleOrNull()?.getJSONObject("games")?.optJSONObject(key)?.getDouble("seconds")
    }

    /** One of the other device's small files, if the list says it goes with it. */
    private fun small(name: String): JSONObject? {
        val number = lists().firstOrNull()?.optJSONObject("onRequest")?.optInt(name, 0)?.takeIf { it > 0 } ?: return null
        val path = names().firstOrNull { it.startsWith("Devices/") && it.endsWith("/$name.json") && ID !in it && OLDER !in it } ?: return null
        return JSONObject(get(path).decodeToString()).takeIf { it.getInt("format") == 1 && it.getInt("generation") >= number }
    }
    fun asked(game: Has, file: String, data: ByteArray) = away {
        small("wants")?.let { wants -> wants.getJSONArray("games").let { all -> (0 until all.length()).any { all.getString(it) == game.key } } && wants.getJSONObject("bios").optString(file) == hex(sha(data)) } == true
    }
    fun asksNothing() = away { small("wants")?.let { it.getJSONArray("games").length() == 0 && it.getJSONObject("bios").length() == 0 } == true }
    fun offers(key: String) = away { small("offers")?.getJSONObject("games")?.has(key) == true }
    fun sends(key: String) = away { small("offers")?.getJSONObject("sends")?.getJSONArray("games")?.let { all -> (0 until all.length()).any { all.getString(it) == key } } == true }
    fun lists(key: String) = away { lists().any { it.getJSONObject("games").has(key) } }
    fun stored(program: ByteArray) = away { names().any { "[${hex(sha(program))}]" in it } }
    /** The save the other device lists beside its list, for a game that is only offered. */
    fun heldSave(key: String): ByteArray? = away {
        small("saves")?.getJSONObject("saves")?.optJSONObject(key)?.getJSONObject("battery")?.let { fetch(it.getJSONObject("files").getJSONObject("sav")) }
    }
    fun listedSave(key: String): ByteArray? = away {
        lists().firstNotNullOfOrNull { it.getJSONObject("saves").optJSONObject(key) }?.getJSONObject("battery")?.let { fetch(it.getJSONObject("files").getJSONObject("sav")) }
    }

    private fun lists() = names().filter { it.startsWith("Devices/") && it.endsWith("/catalog.json") && ID !in it && OLDER !in it }.map { JSONObject(get(it).decodeToString()) }
    private fun fetch(blob: JSONObject) = names().first { "[${blob.getString("hash")}]" in it }.let(::get)

    private fun <T> away(work: () -> T): T = java.util.concurrent.FutureTask(work).also { Thread(it).start() }.get()

    /** The battery saves the other device lists for a game, downloaded. */
    fun savesOf(system: String, program: ByteArray): List<ByteArray> = away {
        lists().mapNotNull { it.getJSONObject("saves").optJSONObject(keyOf(system, program))?.optJSONObject("battery") }
            .onEach { check(it.getJSONArray("clock").length() % 2 == 0 && it.getDouble("date") > 0) }
            .map { fetch(it.getJSONObject("files").getJSONObject("sav")) }
    }

    fun has(title: String, program: ByteArray): Boolean = away {
        lists().any { list ->
            val game = list.getJSONObject("games").optJSONObject(keyOf("nes", program)) ?: return@any false
            val files = game.getJSONObject("files")
            game.getString("title") == title && fetch(files.getJSONObject(game.getString("launch"))).contentEquals(program)
        }
    }
}
