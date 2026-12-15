package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.GameSystem.*
import java.text.Normalizer
import java.util.UUID
import kotlinx.serialization.Serializable

/** One of the player's cheats for a game: its name, its code as the console's emulator takes it, and whether it is on. */
@Serializable
data class Cheat(val name: String, val code: String, val enabled: Boolean = false, val id: String = UUID.randomUUID().toString()) {
    /** The name with the few HTML entities community lists use put back. */
    val shownName: String get() = if ('&' !in name) name else name.replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
}

/**
 * How a console's emulator takes cheats. The order is the host's own numbering (cpp/host.cpp, Host::cheats).
 */
enum class CheatWay {
    /** retro_cheat_set, the emulator's own codes: Game Genie, Action Replay, GameShark and the like. */
    Core,
    /** Dolphin: direct writes to the GameCube's or Wii's main memory, as Action Replay and Gecko codes give them (dolphin-0007). */
    Dolphin,
    /** PPSSPP: CWCheat direct writes to the PSP's memory (ppsspp-0002). */
    Psp,
    /** Flycast: writes to the Dreamcast's main memory, an offset and a value (flycast-0002). */
    Dreamcast,
    /** Azahar: Gateway direct writes, through retro_cheat_set (azahar-0006). */
    Gateway,
    /** No codes of its own: Kestrel Lab writes the values into the console's memory after every frame. */
    Memory,
}

/**
 * The codes each console's emulator takes, checked before they are kept, and the community lists they come in. Only
 * what the emulator can really do is let through: a code the emulator would refuse (or worse, half read) is refused here,
 * with words for the player. As the iPhone app (GameCheats.swift and the files beside it), for the emulators Android has.
 */
object CheatCodes {
    /** How `system` takes cheats; null when it can't take any. */
    fun way(system: GameSystem): CheatWay? = when (system) {
        Nes, Snes, Genesis, SegaCd, MasterSystem, GameGear, Sg1000, GameBoy, GameBoyColor, GameBoyAdvance, N64, Ps1, Ds -> CheatWay.Core
        GameCube, Wii -> CheatWay.Dolphin
        Psp -> CheatWay.Psp
        Dreamcast -> CheatWay.Dreamcast
        N3ds -> CheatWay.Gateway
        in MEMORY -> CheatWay.Memory
        else -> null
    }

    /** Emulators with no codes of their own that give the host the console's main memory (RETRO_MEMORY_SYSTEM_RAM). */
    val MEMORY = setOf(Atari2600, Atari7800, PcEngine, SuperGrafx, Lynx, VirtualBoy, NeoGeoPocket, WonderSwan, Intellivision)

    /** Consoles whose emulators take each code of a list on its own, so a cheat of several is sent as several. */
    private val ONE_AT_A_TIME = setOf(Nes, Snes, Genesis, SegaCd, MasterSystem, GameGear, Sg1000)

    /** The most cheats on at once, where the emulator has a limit. */
    fun mostOn(system: GameSystem): Int = when (way(system)) {
        CheatWay.Gateway -> 64
        CheatWay.Dreamcast, CheatWay.Memory -> 256
        CheatWay.Core -> if (system == Ds) 256 else 128
        else -> Int.MAX_VALUE
    }
    /** PPSSPP's limit, in lines of all the codes that are on. */
    const val PSP_ROWS = 4096

    /** Its folder in libretro-database's cht collection, where there is one for codes this emulator takes. */
    fun directory(system: GameSystem): String? = when (system) {
        Nes -> "Nintendo - Nintendo Entertainment System"
        Snes -> "Nintendo - Super Nintendo Entertainment System"
        GameBoy -> "Nintendo - Game Boy"
        GameBoyColor -> "Nintendo - Game Boy Color"
        GameBoyAdvance -> "Nintendo - Game Boy Advance"
        N64 -> "Nintendo - Nintendo 64"
        Ds -> "Nintendo - Nintendo DS"
        Genesis -> "Sega - Mega Drive - Genesis"
        SegaCd -> "Sega - Mega-CD - Sega CD"
        MasterSystem -> "Sega - Master System - Mark III"
        GameGear -> "Sega - Game Gear"
        Sg1000 -> "Sega - SG-1000"
        Dreamcast -> "Sega - Dreamcast"
        Ps1 -> "Sony - PlayStation"
        Psp -> "Sony - PlayStation Portable"
        else -> null
    }

    /** What to type, for the Cheats screen. */
    fun help(system: GameSystem): String = when (system) {
        Nes -> "Game Genie (6 or 8 letters), Pro Action Replay (8 digits), or an address and value such as 0300:09 or 0300?05:09."
        Snes -> "Game Genie (XXXX-XXXX) or Pro Action Replay (8 digits)."
        Genesis, SegaCd -> "Game Genie (XXXX-XXXX) or an address and value such as FF0A3C:0009 (6 and 4 digits, even address)."
        MasterSystem, GameGear, Sg1000 -> "Game Genie (XXX-XXX or XXX-XXX-XXX) or Pro Action Replay (00XXXXYY or 00XX-XXYY)."
        GameBoy, GameBoyColor -> "GameShark (8 digits) or Game Genie (XXX-XXX or XXX-XXX-XXX)."
        GameBoyAdvance -> "GameShark, Action Replay or CodeBreaker: 8 digits then 8 or 4, a pair per line."
        N64 -> "GameShark: 8 digits and 4, such as 8033B21E 0008, a pair per line."
        Ps1 -> "GameShark: 8 digits and 4, such as 80012345 0063, a pair per line."
        Ds -> "Action Replay: two 8-digit words per line."
        GameCube, Wii -> "A direct write to main memory as two 8-digit words per line, as Action Replay and Gecko codes give them. Turning a code off stops further writes; some changes last until the game resets."
        Psp -> "CWCheat direct writes: two 8-digit words per line. _L lines from a PSP cheat file can be pasted as they are."
        N3ds -> "Gateway direct writes: two 8-digit words per line. Base address and reset lines work. Choose codes for your game's update version."
        Dreamcast -> "A RAM offset and a value in hex, such as 001000:00FF. 2, 4 or 8 value digits for an 8-, 16- or 32-bit write."
        else -> if (way(system) == CheatWay.Memory) "An offset in the console's memory and a value in hex, such as 00C2:63. 2, 4 or 8 value digits " +
            "for 1, 2 or 4 bytes, lowest byte first. Several on their own lines. The value is put back after every frame." else ""
    }

    /** What the emulator is given for `input`, or null when this console's emulator can't take it. */
    fun canonical(system: GameSystem, input: String): String? = when (way(system)) {
        CheatWay.Dolphin -> dolphinWords(input)?.let(::pairs)
        CheatWay.Psp -> pspWords(input)?.let(::pairs)
        CheatWay.Gateway -> gateway(input)
        CheatWay.Dreamcast -> memoryWrites(input, DREAMCAST_RAM)?.let(::writesText)
        CheatWay.Memory -> memoryWrites(input, MEMORY_LIMIT)?.let(::writesText)
        CheatWay.Core -> core(system, input)
        null -> null
    }

    /** What goes to the emulator for the cheats that are on: codes, or numbers, as [CheatWay] says. */
    class Payload(val codes: Array<String>, val words: IntArray)

    fun payload(system: GameSystem, cheats: List<Cheat>): Payload {
        val on = cheats.filter { it.enabled }
        return when (way(system)) {
            CheatWay.Core, CheatWay.Gateway -> {
                val codes = on.mapNotNull { canonical(system, it.code) }.flatMap { if (system in ONE_AT_A_TIME) it.split('+') else listOf(it) }
                Payload(codes.toTypedArray(), IntArray(0))
            }
            CheatWay.Dolphin -> Payload(emptyArray(), on.mapNotNull { dolphinWords(it.code) }.flatMap { it.asList() }.toIntArray())
            CheatWay.Psp -> Payload(emptyArray(), on.mapNotNull { pspWords(it.code) }.flatMap { it.asList() }.toIntArray())
            CheatWay.Dreamcast, CheatWay.Memory -> Payload(emptyArray(), on.mapNotNull { memoryWrites(it.code, if (system == Dreamcast) DREAMCAST_RAM else MEMORY_LIMIT) }
                .flatten().flatMap { listOf(it.offset.toInt(), it.width, it.value.toInt()) }.toIntArray())
            null -> Payload(emptyArray(), IntArray(0))
        }
    }

    /** Whether turning on one more of `cheats` would pass the emulator's limit. */
    fun tooMany(system: GameSystem, on: List<Cheat>): Boolean =
        on.size > mostOn(system) || (system == Psp && on.sumOf { (pspWords(it.code)?.size ?: 0) / 2 } > PSP_ROWS)

    // ---- The emulators' own codes ------------------------------------------------------------------------------------

    private fun core(system: GameSystem, input: String): String? {
        var code = input.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("+").uppercase()
        if (system == Ds) return actionReplayDs(code)
        if (code.length !in 6..1024) return null
        val group = when (system) {
            Nes -> "(?:[APZLGITYEOXUKSVN]{6}|[APZLGITYEOXUKSVN]{8}|[0-9A-F]{8}|[0-9A-F]{4}(?:\\?[0-9A-F]{2})?:[0-9A-F]{2})"
            Snes -> "(?:[0-9A-F]{4}-[0-9A-F]{4}|[0-9A-F]{8})"
            Genesis, SegaCd -> {
                code = code.replace(Regex("([0-9A-F]{6})[- ]([0-9A-F]{4})(?=\\+|$)"), "$1:$2")
                // Odd addresses: clownmdemu refuses them.
                if (Regex("(?:^|\\+)[0-9A-F]{5}[13579BDF]:").containsMatchIn(code)) return null
                "(?:[0-9A-HJ-NPR-TV-Z]{4}-[0-9A-HJ-NPR-TV-Z]{4}|[0-9A-F]{6}:[0-9A-F]{4})"
            }
            MasterSystem, GameGear, Sg1000 -> "(?:[0-9A-F]{3}-[0-9A-F]{3}(?:-[0-9A-F]{3})?|00[0-9A-F]{6}|00[0-9A-F]{2}-[0-9A-F]{4})"
            GameBoy, GameBoyColor -> "(?:[0-9A-F]{8}|[0-9A-F]{3}-[0-9A-F]{3}(?:-[0-9A-F]{3})?)"
            GameBoyAdvance -> {
                // mGBA wants a space between address and value, also for CodeBreaker's shorter values.
                code = code.replace(Regex("([0-9A-F]{8})[ +]?([0-9A-F]{8}|[0-9A-F]{4})(?=\\+|$)"), "$1 $2")
                "[0-9A-F]{8} (?:[0-9A-F]{8}|[0-9A-F]{4})"
            }
            Ps1, N64 -> "[0-9A-F]{8}[ +][0-9A-F]{4}"
            else -> return null
        }
        return code.takeIf { Regex("^$group(?:\\+$group)*$").matches(it) }
    }

    /** melonDS's Action Replay engine as cores/patches/melonds-0001 checks it: whole pairs, its own op codes only. */
    private fun actionReplayDs(code: String): String? {
        val fields = code.split('+', ' ', '\t').filter { it.isNotEmpty() }
        if (fields.size !in 2..128 || fields.size % 2 != 0) return null
        val words = fields.map { field -> if (field.length != 8 || !field.all(::isHex)) return null; field.toLong(16) }
        var index = 0
        while (index < words.size) {
            val op = (words[index] ushr 24).toInt()
            val value = words[index + 1]
            if (op in 0xC0..0xCF && op != 0xC0 && op != 0xC5 && op != 0xC6) return null
            if (op in 0xDD..0xDF) return null
            if ((op == 0xC0 || op >= 0xF0) && value > 65535) return null
            index += 2
            if (op shr 4 == 0xE) {
                val rows = (value / 8 + if (value % 8 == 0L) 0 else 1)
                if (rows > (words.size - index) / 2) return null
                index += rows.toInt() * 2
            }
        }
        return fields.chunked(2).joinToString("+") { "${it[0]} ${it[1]}" }
    }

    // ---- Direct writes -----------------------------------------------------------------------------------------------

    /** Action Replay and Gecko's plain single-address writes to MEM1, as dolphin-0007 takes them. */
    fun dolphinWords(input: String): IntArray? {
        val fields = input.split('+', ' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
        if (fields.size !in 2..128 || fields.size % 2 != 0) return null
        val words = fields.map { field -> if (field.length != 8 || !field.all(::isHex)) return null; field.toLong(16) }
        for (index in words.indices step 2) {
            val command = words[index]
            val value = words[index + 1]
            val type = command ushr 25
            if (type > 2) return null
            val width = 1L shl type.toInt()
            val offset = command and 0x01ff_ffff
            if (offset > 0x0180_0000 - width || offset % width != 0L) return null
            if (type == 0L && (offset == 0L || value > 0xff)) return null
            if (type == 1L && value > 0xffff) return null
        }
        return words.map { it.toInt() }.toIntArray()
    }

    /** CWCheat writes to the PSP's user memory, as ppsspp-0002 takes them. "_L" and "0x" may be there. */
    fun pspWords(input: String): IntArray? {
        val fields = input.uppercase().split('+', ' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
        if (fields.isEmpty() || fields.size > 192) return null
        val words = mutableListOf<Long>()
        var index = 0
        while (index < fields.size) {
            if (fields[index] == "_L") index++
            if (index + 1 >= fields.size) return null
            for (token in fields.subList(index, index + 2)) {
                val hex = token.removePrefix("0X")
                if (hex.length != 8 || !hex.all(::isHex)) return null
                words += hex.toLong(16)
            }
            val op = words[words.size - 2]
            val value = words[words.size - 1]
            val type = op ushr 28
            val offset = op and 0x0fff_ffff
            if (type > 2 || (op == 0L && value == 0L) || (type == 1L && value > 0xffff)) return null
            val width = if (type == 0L) (if (value > 0xffff) 4L else if (value > 0xff) 2L else 1L) else 1L shl type.toInt()
            if (offset > 0x0380_0000 - width || offset % width != 0L) return null
            index += 2
        }
        return words.map { it.toInt() }.toIntArray()
    }

    private fun pairs(words: IntArray): String = (words.indices step 2).joinToString("+") { "%08X %08X".format(words[it], words[it + 1]) }

    /** Azahar's process image, heap, linear heap and New 3DS linear heap: where Gateway writes may go (azahar-0006). */
    private val RAM_3DS = listOf(0x0010_0000L until 0x0400_0000L, 0x0800_0000L until 0x1000_0000L, 0x1400_0000L until 0x1C00_0000L,
        0x3000_0000L until 0x4000_0000L)

    /** A whole Gateway code, or null: dropping a guard line from a code of several would make its writes unconditional. */
    fun gateway(input: String): String? {
        var base = 0L
        var write = false
        val lines = mutableListOf<String>()
        for (raw in input.split('\n', '+')) {
            val fields = raw.trim().split(' ', '\t').filter { it.isNotEmpty() }
            if (fields.isEmpty()) continue
            if (lines.size == 128 || fields.size != 2 || fields.any { it.length != 8 || !it.all(::isHex) }) return null
            val left = fields[0].toLong(16)
            val right = fields[1].toLong(16)
            when {
                left == 0xD300_0000L -> base = right
                left == 0xD200_0000L && right == 0L -> base = 0
                else -> {
                    val type = left ushr 28
                    if (type > 2) return null
                    val width = 4L shr type.toInt()
                    val address = base + (left and 0x0FFF_FFFF)
                    if (RAM_3DS.none { address in it && address + width - 1 in it } || address % width != 0L) return null
                    if ((type == 1L && right > 0xFFFF) || (type == 2L && right > 0xFF)) return null
                    write = true
                }
            }
            lines += "%08X %08X".format(left, right)
        }
        return if (write) lines.joinToString("\n") else null
    }

    // ---- Memory writes -----------------------------------------------------------------------------------------------

    class MemoryWrite(val offset: Long, val width: Int, val value: Long)

    private const val DREAMCAST_RAM = 16L * 1024 * 1024
    /** The largest memory a console of [MEMORY] has, with room to spare; the host checks against the real size. */
    private const val MEMORY_LIMIT = 16L * 1024 * 1024

    /** "offset:value" writes, one per line (or joined by +); the value's digits give its width. Null if any is wrong. */
    fun memoryWrites(input: String, size: Long): List<MemoryWrite>? {
        val parts = input.split('\n', '+').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 64) return null
        return parts.map { part ->
            val halves = part.split(':')
            if (halves.size != 2) return null
            val (offset, value) = halves.map { it.trim() }
            if (offset.length !in 1..8 || value.length !in setOf(2, 4, 8) || !(offset + value).all(::isHex)) return null
            val width = value.length / 2
            val at = offset.toLong(16)
            if (at > size - width) return null
            MemoryWrite(at, width, value.toLong(16))
        }
    }

    private fun writesText(writes: List<MemoryWrite>): String =
        writes.joinToString("+") { "%06X:%0${it.width * 2}X".format(it.offset, it.value) }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'A'..'F' || c in 'a'..'f'

    // ---- Files of codes -----------------------------------------------------------------------------------------------

    /**
     * The cheats in a file: RetroArch's .cht, a PSP CWCheat .ini (`_C0`/`_C1` names), a Dolphin game .ini ([ActionReplay]
     * or [Gecko]) or a 3DS Gateway .txt ([name] lines). Codes the emulator can't take are left out. `discId`: a PSP game's
     * serial, for a CWCheat file of several games.
     */
    fun parse(text: String, system: GameSystem, discId: String? = null): List<Cheat> {
        val lines = text.lines().map { it.trim().trimStart('﻿') }
        if (system == N3ds) return parseGateway(lines)
        if (system == Psp && lines.any { it.startsWith("_C0 ") || it.startsWith("_C1 ") }) return parsePspIni(lines, discId)
        if (way(system) == CheatWay.Dolphin && lines.any { it == "[ActionReplay]" || it == "[Gecko]" }) return parseDolphinIni(lines)
        val entries = sortedMapOf<Int, MutableMap<String, String>>()
        for (line in lines) {
            val pair = line.split('=', limit = 2)
            if (pair.size != 2) continue
            val key = pair[0].trim().split('_', limit = 2)
            if (key.size != 2 || !key[0].startsWith("cheat")) continue
            val n = key[0].removePrefix("cheat").toIntOrNull()?.takeIf { it >= 0 } ?: continue
            entries.getOrPut(n) { mutableMapOf() }[key[1]] = pair[1].trim().trim('"')
        }
        if (system == Dreamcast) return dreamcastCht(entries)
        return entries.values.withIndex().mapNotNull { (ordinal, row) ->
            if (row["handler"] == "1") return@mapNotNull null
            val code = row["code"]?.let { canonical(system, it) } ?: return@mapNotNull null
            Cheat(row["desc"]?.takeIf { it.isNotEmpty() } ?: "Cheat ${ordinal + 1}", code)
        }
    }

    /** RetroArch's own memory cheats, for the Dreamcast: only constant 8-, 16- and 32-bit writes. */
    private fun dreamcastCht(entries: Map<Int, Map<String, String>>): List<Cheat> {
        // A conditional cheat controls the next one turned on, which may be anything in the file: none of it is taken.
        if (entries.values.any { it["handler"] == "1" && (number(it["cheat_type"]) ?: 0) in 4..7 }) return emptyList()
        return entries.values.withIndex().mapNotNull { (ordinal, row) ->
            if (row["handler"] != "1" || number(row["cheat_type"]) != 1L || number(row["repeat_count"] ?: "1") != 1L ||
                number(row["rumble_type"] ?: "0") != 0L) return@mapNotNull null
            val size = number(row["memory_search_size"])?.takeIf { it in 3..5 } ?: return@mapNotNull null
            val address = number(row["address"]) ?: return@mapNotNull null
            var value = number(row["value"]) ?: return@mapNotNull null
            val width = 1 shl (size - 3).toInt()
            if (width < 4 && value >= 1L shl (width * 8) || value > 0xFFFF_FFFFL || address > DREAMCAST_RAM - width) return@mapNotNull null
            value = when ((row["big_endian"] ?: "false").lowercase()) {
                "false", "0" -> value
                "true", "1" -> when (width) {
                    2 -> java.lang.Short.reverseBytes(value.toInt().toShort()).toLong() and 0xFFFF
                    4 -> Integer.reverseBytes(value.toInt()).toLong() and 0xFFFF_FFFFL
                    else -> value
                }
                else -> return@mapNotNull null
            }
            Cheat(row["desc"]?.takeIf { it.isNotEmpty() } ?: "Cheat ${ordinal + 1}", writesText(listOf(MemoryWrite(address, width, value))))
        }
    }

    /** RetroArch's numbers: C's strtoul with base 0 (0x for hex, a leading 0 for octal). */
    private fun number(raw: String?): Long? {
        if (raw.isNullOrEmpty() || raw[0] == '+' || raw[0] == '-') return null
        return when {
            raw.lowercase().startsWith("0x") -> raw.drop(2).toLongOrNull(16)
            raw.length > 1 && raw[0] == '0' -> raw.toLongOrNull(8)
            else -> raw.toLongOrNull()
        }
    }

    private fun parseGateway(lines: List<String>): List<Cheat> {
        val result = mutableListOf<Cheat>()
        var name: String? = null
        val rows = mutableListOf<String>()
        fun finish() {
            val title = name
            if (!title.isNullOrEmpty()) gateway(rows.joinToString("\n"))?.let { result += Cheat(title, it) }
            rows.clear()
        }
        for (line in lines) {
            if (line.startsWith("[") && line.endsWith("]")) {
                finish()
                name = line.substring(1, line.length - 1).trim()
            } else if (name != null && line.isNotEmpty() && !line.startsWith("*")) rows += line
        }
        finish()
        return result
    }

    private fun parsePspIni(lines: List<String>, discId: String?): List<Cheat> {
        val ids = lines.filter { it.startsWith("_S ") }.map { serial(it.drop(3)) }.toSet()
        val target = discId?.let(::serial)
        if (ids.size > 1 && target == null) return emptyList()
        val result = mutableListOf<Cheat>()
        var name: String? = null
        val rows = mutableListOf<String>()
        var inGame = ids.isEmpty()
        fun finish() {
            val title = name
            if (inGame && !title.isNullOrEmpty()) pspWords(rows.joinToString("\n"))?.let { result += Cheat(title, pairs(it)) }
            name = null
            rows.clear()
        }
        for (line in lines) when {
            line.startsWith("_S ") -> { finish(); inGame = target == null || serial(line.drop(3)) == target }
            line.startsWith("_C0 ") || line.startsWith("_C1 ") -> { finish(); name = line.drop(4) }
            name != null && line.isNotEmpty() && !line.startsWith("//") && !line.startsWith("#") -> rows += line
        }
        finish()
        return result
    }

    /** A disc serial with the dash and spaces gone: ULUS-10041 and ULUS10041 are the same. */
    private fun serial(text: String) = text.uppercase().filter { it.isLetterOrDigit() }

    private fun parseDolphinIni(lines: List<String>): List<Cheat> {
        val result = mutableListOf<Cheat>()
        var name: String? = null
        val rows = mutableListOf<String>()
        var codes = false
        fun finish() {
            val title = name
            if (title != null) dolphinWords(rows.joinToString("+"))?.let { result += Cheat(title, pairs(it)) }
            name = null
            rows.clear()
        }
        for (line in lines) when {
            line.startsWith("[") -> { finish(); codes = line == "[ActionReplay]" || line == "[Gecko]" }
            codes && line.startsWith("$") -> { finish(); name = line.drop(1).trim().ifEmpty { null } }
            codes && name != null && line.isNotEmpty() && line[0] !in "*#;" -> rows += line
        }
        finish()
        return result
    }

    // ---- Finding a game's file in a list ------------------------------------------------------------------------------

    fun words(text: String): List<String> = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /**
     * The files of `catalog` (paths ending in .cht) whose names have every word of `query`, each as the start of one of
     * theirs: those that begin with the query first, then by name.
     */
    fun matches(catalog: List<String>, query: String): List<String> {
        val terms = words(query)
        if (terms.isEmpty()) return emptyList()
        return catalog.mapNotNull { path ->
            val tokens = words(path.substringAfterLast('/').removeSuffix(".cht"))
            if (!terms.all { term -> tokens.any { it.startsWith(term) } }) null
            else path to if (tokens.size >= terms.size && tokens.subList(0, terms.size) == terms) 0 else 1
        }.sortedWith(compareBy<Pair<String, Int>> { it.second }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.first }).map { it.first }
    }

    /** The game's title as the lists name games: without what the player's file name adds in brackets. */
    fun query(title: String) = title.substringBefore(" (").substringBefore(" [").trim()
}
