package com.samgoldsteinm.kestrellab.netplay

import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The running game, as a room sees it. Called only from inside [NetplaySession.before], on its thread, between two frames. */
interface NetplayGame {
    /** The whole state, or null when this game has none. */
    fun state(): ByteArray?
    fun load(state: ByteArray): Boolean
    /**
     * Piece `index` of `count` of the console's main memory (RETRO_MEMORY_SYSTEM_RAM), for the memory check; null when the
     * emulator gives none.
     */
    fun memoryPiece(index: Int, count: Int): ByteArray? = null
    /** One frame without picture or sound, with nothing pressed. */
    fun runQuietly()
    /** This device's player 1 now. Must not call the session. */
    fun pad(): NetPad
    /**
     * A large console, the host's (docs/online-cores.md, section 4): the saves a match starts from, by name. "battery" is the
     * emulator's save memory; the others are files of the console's save folder.
     */
    fun savePackage(): Map<String, ByteArray> = emptyMap()
    /**
     * A large console: the game starts again from cold, with only these saves, every controller plugged in and the console's
     * clock at `clock` (seconds since 1970). Returns at once; `done` is called, from any thread, once the new game is ready
     * for its first frame. False when this game can't.
     */
    fun restart(files: Map<String, ByteArray>, clock: Long, done: () -> Unit): Boolean = false
}

/** One player's controller for one frame: bit n of `buttons` is RETRO_DEVICE_ID_JOYPAD n. */
class NetPad(val buttons: Int, val lx: Short, val ly: Short, val rx: Short, val ry: Short)

/** What the host plays. A joiner needs the same file, core and core options. */
data class GameDescription(
    val title: String,
    /** The console, by the iPhone's name for it. */
    val system: String,
    /** The file's SHA-256 in lower case; null above 64 MB. */
    val sha256: String?,
    val contentKey: String?,
    val size: Long,
    /** "mgba_libretro" */
    val core: String,
    /** Every core option's value. */
    val options: Map<String, String> = emptyMap(),
    /** Everything about the core that has to match, `<core>@<revision>+<patch set>:<cpu>` (docs/online-cores.md, section 1). Null from older apps. */
    val build: String? = null,
    /**
     * The system files the host's emulator reads, by the name it read and their SHA-256 (docs/online-cores.md, section 2).
     * Empty when it uses its own stand-in. A file is never sent, only its fingerprint.
     */
    val bios: List<Bios> = emptyList(),
) {
    class Bios(val name: String, val sha256: String)

    /** The same game file. Its name and title don't matter. */
    fun sameGame(other: GameDescription): Boolean =
        system == other.system && ((sha256 != null && sha256 == other.sha256) || (contentKey != null && contentKey == other.contentKey))

    fun sameCore(other: GameDescription): Boolean = core.equals(other.core, ignoreCase = true)

    internal fun json(): JsonObject = buildJsonObject {
        put("title", title)
        put("system", system)
        put("sha256", sha256)
        put("contentKey", contentKey)
        put("size", size)
        put("core", core)
        build?.let { put("build", it) }
        if (bios.isNotEmpty()) put("bios", buildJsonArray {
            bios.forEach { add(buildJsonObject { put("name", it.name); put("sha256", it.sha256) }) }
        })
        put("options", buildJsonObject { options.forEach { (key, value) -> put(key, value) } })
    }

    /** The fingerprints two devices compare a game by. */
    class Identity(val sha256: String?, val contentKey: String)

    companion object {
        internal fun from(json: JsonObject): GameDescription = GameDescription(
            title = json.text("title").orEmpty(),
            system = json.text("system").orEmpty(),
            sha256 = json.text("sha256"),
            contentKey = json.text("contentKey"),
            size = json.text("size")?.toLongOrNull() ?: 0,
            core = json.text("core").orEmpty(),
            build = json.text("build")?.takeIf { it.length <= 120 && it.all { c -> c.isLetterOrDigit() || c in "_-@+:." } },
            bios = (json["bios"] as? JsonArray).orEmpty().take(8).mapNotNull { item ->
                val name = (item as? JsonObject)?.text("name")?.takeIf { it.length <= 64 && '/' !in it && '\\' !in it && !it.startsWith(".") }
                val sha = (item as? JsonObject)?.text("sha256")?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }
                if (name != null && sha != null) Bios(name, sha) else null
            },
            options = (json["options"] as? JsonObject).orEmpty().mapNotNull { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { key to it } }.toMap(),
        )

        /**
         * Reads a game of `size` bytes once, from the start. For a zipped game pass the game inside, or use [contentKey] with the
         * CRC the zip already holds.
         */
        fun identify(size: Long, open: () -> InputStream): Identity = open().use { input ->
            val sha = MessageDigest.getInstance("SHA-256")
            if (size > WHOLE) {
                sha.update(input.readNBytesOrFail(PART))
                var left = size - 2L * PART
                while (left > 0) {
                    val skipped = input.skip(left)
                    if (skipped > 0) left -= skipped else if (input.read() >= 0) left-- else throw java.io.EOFException()
                }
                sha.update(input.readNBytesOrFail(PART))
                return Identity(null, "ends:${sha.digest().hex()}:$size")
            }
            val crc = CRC32()
            val buffer = ByteArray(1 shl 18)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                crc.update(buffer, 0, read)
                if (size <= HASHED) sha.update(buffer, 0, read)
            }
            Identity(if (size <= HASHED) sha.digest().hex() else null, contentKey(crc.value, size))
        }

        /**
         * A disc of several files: `disc:<SHA-256>:<total size>`, over each track file's own key followed by a line feed, in the
         * order of its sheet (docs/online-cores.md). Each track is its size and a way to read it.
         */
        fun discKey(tracks: List<Pair<Long, () -> InputStream>>): String {
            val keys = tracks.joinToString("") { (size, open) -> identify(size, open).contentKey + "\n" }
            return "disc:${MessageDigest.getInstance("SHA-256").digest(keys.toByteArray()).hex()}:${tracks.sumOf { it.first }}"
        }

        fun contentKey(crc: Long, size: Long): String = "crc:%08x:%d".format(java.util.Locale.ROOT, crc, size)

        private const val PART = 1 shl 20
        private const val HASHED = 64L shl 20
        private const val WHOLE = 512L shl 20

        private fun InputStream.readNBytesOrFail(count: Int) = ByteArray(count).also { java.io.DataInputStream(this).readFully(it) }
    }
}

enum class NetplayPhase {
    /** Asking the lobby for a room. */
    OPENING,
    /** The host's room is open, with no one else playing yet. The game runs. */
    WAITING,
    /** A joiner, waiting for the host to say which game it plays. */
    FINDING,
    /** [NetplayStatus.game] is the host's game: [NetplaySession.accept] or [NetplaySession.decline]. */
    FOUND,
    CONNECTING,
    /** The host's game is on its way to everyone. No one's game runs. */
    SYNCING,
    PLAYING,
    /** Over, for the reason in [NetplayStatus.problem]. */
    ENDED,
}

data class NetplayStatus(
    val phase: NetplayPhase,
    val host: Boolean,
    /** Null until the lobby has given a room. */
    val code: String? = null,
    /** This device's player, from 0. */
    val slot: Int = 0,
    val game: GameDescription? = null,
    /** Everyone in the game, by player from 0, this device included. */
    val players: Map<Int, String> = emptyMap(),
    /** The slowest player's, in milliseconds. Null until it is known. */
    val roundTrip: Int? = null,
    /** In frames. */
    val delay: Int = 0,
    /** Someone's packets go through the relay. */
    val relayed: Boolean = false,
    /** Friends can still join: the lobby is there and a player's place is free. */
    val open: Boolean = false,
    /** The latest thing to tell the player. */
    val notice: String? = null,
    val problem: String? = null,
    /** The room's lobby (docs/online-cores.md, section 7): null in a room whose host has none (an older app's). */
    val lobby: Lobby? = null,
)

/** Everyone in a room's lobby, as the lobby's message 22 lists them. */
data class Lobby(
    /** Seat 1 (the host) first. */
    val seats: List<LobbySeat>,
    /** The host has pressed Start: the room plays. */
    val begun: Boolean,
    /** This device waits in the lobby: the host's until Start, a joiner's until the host starts it with them. */
    val waiting: Boolean,
    /** The emulator build the room plays on, once started. */
    val build: String?,
    /** The host's name. */
    val host: String,
    /** A large console's room: no one joins a match under way. */
    val large: Boolean,
)

/**
 * One player in the lobby. `seat` is 1 to 4; `status` one of message 23's: checking, ready, missing, file, bios, old.
 * `slot` is the host's own handle for the player (-1 elsewhere), `playing` whether they are in the game under way.
 */
data class LobbySeat(val seat: Int, val name: String, val device: String, val status: String, val you: Boolean = false, val slot: Int = -1,
                     val playing: Boolean = false, val need: String? = null, val common: Boolean = true)
