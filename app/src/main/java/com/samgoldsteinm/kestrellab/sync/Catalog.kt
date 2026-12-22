package com.samgoldsteinm.kestrellab.sync

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

// The iPhone app's sync folder, format 2 (Texel/Sync; docs/sync-format.md of the Windows app). Written here exactly as the
// iPhone writes it: identifiers in capitals, dates as seconds since 2001, and a clock as one list of devices and counts.

open class SyncProblem(message: String) : Exception(message)

/** The player stopped a sync. What was sent stays, and the next sync carries on from there. */
class SyncStopped : SyncProblem("Stopped. What was sent is kept: sync again to carry on.")

data class Blob(val hash: String, val size: Long) {
    val parts: Int get() = if (size == 0L) 1 else ((size - 1) / PART + 1).toInt()
    companion object { const val PART = 32L shl 20 }
}

data class SharedGame(val title: String, val system: String, val launch: String, val files: Map<String, Blob>, val copy: String?) {
    /** The same on every device that has the same game. */
    val key: String
        get() {
            val hash = MessageDigest.getInstance("SHA-256")
            fun append(text: String) { hash.update(text.toByteArray()); hash.update(0) }
            append(system)
            copy?.let { append("copy"); append(it) }
            for (path in files.keys.sorted()) {
                if (files.size > 1) { append(path); append(if (path == launch) "launch" else "file") }
                append(files.getValue(path).hash)
            }
            return hash.digest().hex()
        }
    val size: Long get() = files.values.sumOf { it.size }
}

/** One device's version of a save. The clock says which versions it already knew about. */
data class Revision(val id: String, val writer: String, val device: String, val clock: Map<String, Long>, val date: Double, val files: Map<String, Blob>) {
    val time: Long get() = ((date + EPOCH) * 1000).toLong()
    fun includes(other: Revision) = other.clock.all { (device, count) -> (clock[device] ?: 0) >= count }
    companion object {
        private const val EPOCH = 978_307_200.0
        fun dateOf(time: Long) = time / 1000.0 - EPOCH
    }
}

/** Which generation of each small file beside the list goes with it (docs/sync-on-request.md). A list with this is from a version that knows them. */
data class Request(val wants: Long? = null, val offers: Long? = null, val saves: Long? = null)

/** What a device asks the others for: games by key, system files by place and hash. */
data class Wants(val writer: String, val generation: Long, val games: Set<String>, val system: Map<String, String>) {
    fun json(): String = buildJsonObject {
        put("format", 1)
        put("generation", generation)
        put("writer", writer)
        putJsonArray("games") { games.sorted().forEach { add(it) } }
        putJsonObject("bios") { system.toSortedMap().forEach { (path, hash) -> put(path, hash) } }
    }.toString()

    companion object {
        fun read(text: String): Wants {
            val json = Json.parseToJsonElement(text).jsonObject
            if (json.getValue("format").jsonPrimitive.int != 1) throw SyncProblem("That device's list was written by a different version of Kestrel Lab. Update both and try again.")
            return Wants(json.getValue("writer").jsonPrimitive.content, json.getValue("generation").jsonPrimitive.long,
                json["games"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }.toSet(),
                json["bios"]?.jsonObject.orEmpty().mapValues { it.value.jsonPrimitive.content })
        }
    }
}

class Catalog(val writer: String, var generation: Long = 0, val games: MutableMap<String, SharedGame> = sortedMapOf(),
              val saves: MutableMap<String, MutableMap<String, Revision>> = sortedMapOf(),
              /** The player's own BIOS and system files, by where they are in the System folder. */
              val system: MutableMap<String, Blob> = sortedMapOf(),
              var request: Request? = null,
              /** In `offers.json`: the games and system files the player chose to send, which the others add by themselves. */
              val sends: MutableSet<String> = sortedSetOf(), val sendsSystem: MutableMap<String, String> = sortedMapOf(),
              /** HD texture packs, by their path in Texture Packs ("GameCube and Wii/GALE01/…"), and manuals, by name. */
              val textures: MutableMap<String, Blob> = sortedMapOf(), val manuals: MutableMap<String, Blob> = sortedMapOf()) {
    fun json(): String = buildJsonObject {
        putHead(FORMAT)
        putGames()
        putSaves()
        // Older iPhone versions read this only with all three kinds in it.
        if (system.isNotEmpty() || textures.isNotEmpty() || manuals.isNotEmpty()) putExtras()
        request?.let { numbers ->
            putJsonObject("onRequest") {
                numbers.wants?.let { put("wants", it) }
                numbers.offers?.let { put("offers", it) }
                numbers.saves?.let { put("saves", it) }
            }
        }
    }.toString()

    /** `offers.json`: what is on this device and hasn't been sent. */
    fun offersJson(): String = buildJsonObject {
        putHead(1)
        putGames()
        putExtras()
        putJsonObject("sends") {
            putJsonArray("games") { sends.sorted().forEach { add(it) } }
            putJsonObject("bios") { sendsSystem.toSortedMap().forEach { (path, hash) -> put(path, hash) } }
        }
    }.toString()
    /** `saves.json`: the saves of games that are only offered. */
    fun savesJson(): String = buildJsonObject { putHead(1); putSaves() }.toString()

    private fun JsonObjectBuilder.putHead(format: Int) {
        put("format", format)
        put("generation", generation)
        put("writer", writer)
    }

    private fun JsonObjectBuilder.putGames() {
        putJsonObject("games") {
            games.toSortedMap().forEach { (key, game) ->
                putJsonObject(key) {
                    put("title", game.title)
                    put("system", game.system)
                    put("launch", game.launch)
                    files(game.files)
                    game.copy?.let { put("copyID", it) }
                }
            }
        }
    }

    private fun JsonObjectBuilder.putSaves() {
        putJsonObject("saves") {
            saves.toSortedMap().forEach { (key, slots) ->
                putJsonObject(key) { slots.toSortedMap().forEach { (slot, revision) -> put(slot, revision(revision)) } }
            }
        }
    }

    private fun JsonObjectBuilder.putExtras() {
        putJsonObject("extras") {
            blobs("bios", system)
            blobs("manuals", manuals)
            blobs("textures", textures)
        }
    }

    companion object {
        const val FORMAT = 2

        fun revision(revision: Revision) = buildJsonObject {
            put("id", revision.id)
            put("writer", revision.writer)
            put("deviceName", revision.device)
            putJsonArray("clock") { revision.clock.toSortedMap().forEach { (device, count) -> add(device); add(count) } }
            put("date", revision.date)
            files(revision.files)
        }

        private fun JsonObjectBuilder.files(files: Map<String, Blob>) = blobs("files", files)
        private fun JsonObjectBuilder.blobs(name: String, files: Map<String, Blob>) = putJsonObject(name) {
            files.toSortedMap().forEach { (path, blob) -> putJsonObject(path) { put("hash", blob.hash); put("size", blob.size) } }
        }

        /** A list, or with another format one of the small files beside it, which leave out what they don't hold. */
        fun read(text: String, wanted: Int = FORMAT): Catalog {
            val json = Json.parseToJsonElement(text).jsonObject
            val format = json.getValue("format").jsonPrimitive.int
            if (format != wanted) throw SyncProblem("That device's list was written by a different version of Kestrel Lab. Update both and try again.")
            val catalog = Catalog(json.text("writer"), json.getValue("generation").jsonPrimitive.long)
            (if (wanted == FORMAT) json.getValue("games") else json["games"])?.jsonObject?.forEach { (key, value) ->
                val game = value.jsonObject
                catalog.games[key] = SharedGame(game.text("title"), game.text("system"), game.text("launch"), files(game), game["copyID"]?.jsonPrimitive?.contentOrNull)
            }
            (if (wanted == FORMAT) json.getValue("saves") else json["saves"])?.jsonObject?.forEach { (key, slots) ->
                catalog.saves[key] = slots.jsonObject.mapValuesTo(sortedMapOf()) { revision(it.value) }
            }
            json["extras"]?.jsonObject?.let {
                if ("bios" in it) catalog.system += blobs(it, "bios")
                if ("textures" in it) catalog.textures += blobs(it, "textures")
                if ("manuals" in it) catalog.manuals += blobs(it, "manuals")
            }
            json["sends"]?.jsonObject?.let { sends ->
                sends["games"]?.jsonArray?.forEach { catalog.sends += it.jsonPrimitive.content }
                sends["bios"]?.jsonObject?.forEach { (path, hash) -> catalog.sendsSystem[path] = hash.jsonPrimitive.content }
            }
            json["onRequest"]?.jsonObject?.let { numbers ->
                fun number(name: String) = numbers[name]?.jsonPrimitive?.long
                catalog.request = Request(number("wants"), number("offers"), number("saves"))
            }
            return catalog
        }

        fun revision(value: JsonElement): Revision {
            val json = value.jsonObject
            val clock = json.getValue("clock")
            val counts = if (clock is JsonArray) clock.jsonArray.chunked(2).filter { it.size == 2 }.associate { it[0].jsonPrimitive.content to it[1].jsonPrimitive.long }
                else clock.jsonObject.mapValues { it.value.jsonPrimitive.long }
            return Revision(json.text("id"), json.text("writer"), json.text("deviceName"), counts, json.getValue("date").jsonPrimitive.double, files(json))
        }

        private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
        private fun files(json: JsonObject) = blobs(json, "files")
        private fun blobs(json: JsonObject, name: String) = json.getValue(name).jsonObject.mapValues { (_, file) ->
            val hash = file.jsonObject.text("hash")
            val size = file.jsonObject.getValue("size").jsonPrimitive.long
            if (!isHash(hash) || size < 0) throw SyncProblem("A list from another device is damaged. Sync again from that device.")
            Blob(hash, size)
        }
    }
}

/** Where things go in the folder. A file is found again by the hash in its name, so names only have to be readable. */
object Layout {
    private fun clean(text: String, fallback: String): String =
        text.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").split(' ').filter { it.isNotEmpty() }
            .joinToString(" ").let(::short).trim('.', ' ').ifEmpty { fallback }

    /** At most 80 characters and 140 bytes: a file's whole name may have 255, and a letter can take four. */
    /** A game's title as a file name. */
    fun title(text: String) = clean(text, "Manual")

    private fun short(text: String): String {
        var end = 0
        var bytes = 0
        while (end < text.length) {
            val letter = text.codePointAt(end)
            val next = end + Character.charCount(letter)
            bytes += String(Character.toChars(letter)).toByteArray().size
            if (next > 80 || bytes > 140) break
            end = next
        }
        return text.substring(0, end)
    }

    private fun console(system: String) = clean(Consoles.label(system), "Other")

    fun game(game: SharedGame, file: String, hash: String): String {
        val ending = file.substringAfterLast('.', "").let { if (it.length in 1..12) "." + clean(it, "bin") else "" }
        return "Games/${console(game.system)}/${clean(game.title, "Untitled")} [$hash]$ending"
    }

    /** A save's file: `file` is its name in the version, `sav` for an in-game save, `state` and `png` for a state and its picture. */
    fun save(game: SharedGame, device: String, time: Long, hash: String, slot: String = Slots.BATTERY, file: String = "sav"): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(time))
        val ending = when (file) { "sav", "state", "png" -> ".$file"; else -> "" }
        return "Saves/${console(game.system)}/${clean(game.title, "Untitled")}/${clean(Slots.title(slot), "Save")} - ${clean(device, "Device")} - $stamp [$hash]$ending"
    }

    /**
     * A file of a console save or memory card (ConsoleSlots), as the iPhone names it: under its game, or for the console's own
     * saves under "Console storage"; a file of a save folder adds its name to the slot's words.
     */
    fun slotFile(game: SharedGame?, device: String, time: Long, hash: String, slot: String, file: String): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(time))
        val folder = game?.let { "${console(it.system)}/${clean(it.title, "Untitled")}" } ?: "Console storage"
        var what = Slots.title(slot)
        var ending = ""
        if (file != "save") {
            val name = file.substringAfterLast('/')
            val dot = name.lastIndexOf('.')
            what += " · " + if (dot > 0) name.substring(0, dot) else name
            if (dot > 0) ending = "." + clean(name.substring(dot + 1), "bin")
        }
        return "Saves/$folder/${clean(what, "Save")} - ${clean(device, "Device")} - $stamp [$hash]$ending"
    }

    /** One of the player's BIOS or system files. */
    fun system(file: String, hash: String): String = extra("BIOS", file, hash)

    /** A BIOS, texture pack or manual file: `<kind folder>/<its folders>/<name> [<hash>].<ext>`, as the iPhone lays them out. */
    fun extra(kind: String, file: String, hash: String): String {
        val name = file.substringAfterLast('/')
        val ending = name.substringAfterLast('.', "").let { if (it.isEmpty() || '.' !in name) "" else "." + clean(it, "bin") }
        val folders = file.split('/').dropLast(1).joinToString("") { clean(it, "File") + "/" }
        return "$kind/$folders${clean(if ('.' in name) name.substringBeforeLast('.') else name, "File")} [$hash]$ending"
    }
    const val TEXTURES = "Texture packs"
    const val MANUALS = "Manuals"

    // Beside a device's `catalog.json`.
    const val WANTS = "wants.json"
    const val OFFERS = "offers.json"
    const val SAVES = "saves.json"
    /** Nintendo 3DS extra data: a list of its own, written as the main one is (format 2). */
    const val EXTDATA = "3ds-extdata.json"

    fun catalog(device: String, id: String) = "Devices/${clean(device, "Device")} [$id]/catalog.json"

    /** The folder of a game no version here plays yet, or of one made of several files. */
    fun kept(game: SharedGame, key: String) = "${console(game.system)}/${clean(game.title, "Untitled")} [${key.take(8)}]"

    /** The place a received game is kept, named as it was on the other device. */
    fun received(game: SharedGame): String {
        val file = game.launch.substringAfterLast('/')
        val ending = file.substringAfterLast('.', "").let { if (it.length in 1..12) "." + clean(it, "bin") else "" }
        return "${console(game.system)}/${clean(file.substringBeforeLast('.'), "game")}$ending"
    }

    /** The hash in a file's name: `… [<hash>].ending`. */
    fun hashIn(name: String): String? = name.substringAfterLast(" [", "").substringBefore(']').takeIf(::isHash)

    /** A name sent by another device, inside the folder and nowhere else; null for anything else. */
    fun inside(root: File, name: String?): File? {
        if (name.isNullOrEmpty() || name.any { it == '\\' || it == ':' || it.isISOControl() }) return null
        if (name.split('/').any { it.isEmpty() || it.startsWith('.') || it.toByteArray().size > 255 }) return null
        val file = File(root, name)
        return file.takeIf { it.canonicalPath.startsWith(root.canonicalPath + File.separator) }
    }
}

fun isHash(text: String) = text.length == 64 && text.all { it in '0'..'9' || it in 'a'..'f' }
fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

fun fingerprint(stream: InputStream): Blob = stream.use {
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(1 shl 18)
    var size = 0L
    while (true) {
        val read = it.read(buffer)
        if (read < 0) break
        hash.update(buffer, 0, read)
        size += read
    }
    Blob(hash.digest().hex(), size)
}
