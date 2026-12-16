package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.EngineFiles
import java.io.File
import java.util.Base64
import java.util.zip.Inflater
import java.util.zip.ZipFile

/**
 * A Vita game's license, as the iPhone keeps it (VitaLicenseStore): the player's own .rif or work.bin, or the zRIF code
 * that packs one, saved where the Vita emulator reads it, ux0/license/<title ID>/<content ID>.rif. With it the emulator
 * decrypts a protected game (one with sce_pfs) that came without its work.bin when it installs it
 * (cores/patches/vita3k-0002). Nothing is fetched: only what the player gives.
 */
object VitaLicense {
    /** A protected game Play stopped for, to explain (ui/N3dsDecryptionCard). */
    var locked by mutableStateOf<Game?>(null)

    class Problem(message: String) : Exception(message)

    /** A game's identity from its PARAM.SFO. */
    data class Identity(val title: String, val titleId: String, val contentId: String?)

    enum class Source { Attached, Included }

    /** What a game's .vpk holds, for its page: who it is, whether it is protected, and whether it has its work.bin. */
    data class Package(val identity: Identity, val protected: Boolean, val workBin: ByteArray?)

    // MARK: Pure parts (tested on the computer)

    /** The retail content ID also names the emulator's license folder and file. */
    fun matchesContentId(id: String, titleId: String): Boolean {
        val b = id.toByteArray(Charsets.US_ASCII)
        return id.length == 36 && b.size == 36 && b[6] == '-'.code.toByte() && b[16] == '_'.code.toByte() && b[19] == '-'.code.toByte() &&
            id.substring(7, 16) == titleId && id.all { it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
    }

    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 255) or ((b[i + 1].toInt() and 255) shl 8)
    private fun le32(b: ByteArray, i: Int) = le16(b, i).toLong() or (le16(b, i + 2).toLong() shl 16)

    /** A game's identity from PARAM.SFO bytes; null unless it is a game ("gd") with a title and a title ID. */
    fun parseSfo(bytes: ByteArray): Identity? {
        if (bytes.size < 20 || bytes[0] != 0.toByte() || String(bytes, 1, 3, Charsets.US_ASCII) != "PSF") return null
        val keys = le32(bytes, 8).toInt(); val values = le32(bytes, 12).toInt(); val count = le32(bytes, 16).toInt()
        if (keys < 20 || keys > values || values > bytes.size || count > (keys - 20) / 16) return null
        val fields = HashMap<String, String>()
        for (index in 0 until count) {
            val entry = 20 + index * 16
            if (le16(bytes, entry + 2) != 0x0204) continue
            val key = keys + le16(bytes, entry)
            val value = values + le32(bytes, entry + 12).toInt()
            val size = le32(bytes, entry + 4).toInt()
            if (key >= values || value > bytes.size || size <= 0 || size > bytes.size - value) return null
            val end = (key until minOf(values, key + 128)).firstOrNull { bytes[it] == 0.toByte() } ?: return null
            val name = String(bytes, key, end - key, Charsets.UTF_8)
            if (name in setOf("TITLE", "TITLE_ID", "CATEGORY", "CONTENT_ID")) {
                val stop = (value until value + size).firstOrNull { bytes[it] == 0.toByte() } ?: (value + size)
                fields[name] = String(bytes, value, stop - value, Charsets.UTF_8)
            }
        }
        val titleId = fields["TITLE_ID"]?.takeIf { it.isNotEmpty() } ?: return null
        val title = fields["TITLE"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (fields["CATEGORY"] != "gd") return null
        return Identity(title, titleId, fields["CONTENT_ID"]?.takeIf { matchesContentId(it, titleId) })
    }

    /** Checks a license is a 512-byte .rif or work.bin for this content ID. */
    fun check(data: ByteArray, contentId: String) {
        if (data.size != 512) throw Problem("Choose a 512-byte Vita .rif or work.bin license file.")
        val end = (0x10 until 0x40).firstOrNull { data[it] == 0.toByte() } ?: throw Problem("Choose a 512-byte Vita .rif or work.bin license file.")
        val id = String(data, 0x10, end - 0x10, Charsets.US_ASCII)
        if (id.length != 36) throw Problem("Choose a 512-byte Vita .rif or work.bin license file.")
        if (id != contentId) throw Problem("This license belongs to another game or edition.")
    }

    /** The public zRIF DEFLATE dictionary from mmozeiko/pkg2zip (Unlicense): common content-ID prefixes of the format. */
    val dictionary: ByteArray = ByteArray(1024).also { bytes ->
        "00009".toByteArray().copyInto(bytes, 880)
        "000060000700008".toByteArray().copyInto(bytes, 896)
        "0000300004000050_00-ADDCONT00002-PCSG00000000001-PCSE000-PCSF000-PCSC000-PCSD000-PCSA000-PCSB000".toByteArray().copyInto(bytes, 912)
        byteArrayOf(0, 1, 0, 1, 0, 1, 0, 2, 0xef.toByte(), 0xcd.toByte(), 0xab.toByte(), 0x89.toByte(), 0x67, 0x45, 0x23, 0x01).copyInto(bytes, 1008)
    }

    /** A zRIF code's license: base64 of a zlib stream made with the dictionary above. */
    fun decode(code: String): ByteArray {
        val invalid = Problem("This text could not be read as a Vita zRIF license.")
        if (code.length > 4096) throw invalid
        val compressed = runCatching { Base64.getDecoder().decode(code.filter { !it.isWhitespace() }) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: throw invalid
        val inflater = Inflater()
        try {
            inflater.setInput(compressed)
            val output = ByteArray(513)
            var total = 0
            while (!inflater.finished() && total < output.size) {
                val n = inflater.inflate(output, total, output.size - total)
                if (n == 0) {
                    if (inflater.needsDictionary()) inflater.setDictionary(dictionary)
                    else if (inflater.needsInput()) break
                }
                total += n
            }
            if (!inflater.finished() || total != 512 || inflater.remaining != 0) throw invalid
            return output.copyOf(512)
        } catch (e: java.util.zip.DataFormatException) {
            throw invalid
        } finally {
            inflater.end()
        }
    }

    // MARK: On the device

    /** ux0/license in the Vita emulator's folder. Off the main thread (the first look unpacks the emulator's files). */
    private fun root(): File? = EngineFiles.folder(GameSystem.Vita)?.let { File(it, "Vita3K/fs/ux0/license") }

    private fun destination(identity: Identity): File {
        val id = identity.contentId?.takeIf { matchesContentId(it, identity.titleId) } ?: throw Problem("This game does not have a retail Vita content ID.")
        val root = root() ?: throw Problem("The PlayStation Vita emulator isn't in this version.")
        return File(root, "${identity.titleId}/$id.rif")
    }

    /** Reads a game's .vpk: its identity, and whether it is protected and has its own work.bin. Off the main thread. */
    fun read(game: Game): Package? = runCatching {
        KestrelApp.context.contentResolver.openFileDescriptor(Uri.parse(game.uri), "r")?.use { descriptor ->
            ZipFile(File("/proc/self/fd/${descriptor.fd}")).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                val prefix = names.firstOrNull { it.endsWith("sce_sys/param.sfo", true) }?.dropLast("sce_sys/param.sfo".length) ?: return@use null
                val sfo = zip.getEntry(prefix + "sce_sys/param.sfo")?.takeIf { it.size in 1..(256 * 1024) } ?: return@use null
                val identity = parseSfo(zip.getInputStream(sfo).use { it.readBytes() }) ?: return@use null
                val work = zip.getEntry(prefix + "sce_sys/package/work.bin")?.takeIf { it.size == 512L }?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
                Package(identity, names.any { it.equals(prefix + "sce_pfs/files.db", true) }, work)
            }
        }
    }.getOrNull()

    /** Where the game's license comes from, or null when it has none. Off the main thread. */
    fun source(pack: Package): Source? {
        val id = pack.identity.contentId ?: return null
        val attached = runCatching { destination(pack.identity) }.getOrNull()
        if (attached?.isFile == true && runCatching { check(attached.readBytes(), id) }.isSuccess) return Source.Attached
        if (pack.workBin != null && runCatching { check(pack.workBin, id) }.isSuccess) return Source.Included
        return null
    }

    private fun save(data: ByteArray, identity: Identity) {
        val file = destination(identity)
        check(data, identity.contentId!!)
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeBytes(data)
        if (!part.renameTo(file)) { part.delete(); throw Problem("The license couldn’t be saved.") }
    }

    /** Attaches the player's .rif or work.bin. Off the main thread. */
    fun attach(uri: Uri, identity: Identity) {
        val data = KestrelApp.context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(513)
            var total = 0
            while (total < buffer.size) { val n = input.read(buffer, total, buffer.size - total); if (n < 0) break; total += n }
            buffer.copyOf(total)
        } ?: throw Problem("Choose a 512-byte Vita .rif or work.bin license file.")
        save(data, identity)
    }

    /** Attaches the license a zRIF code packs. Off the main thread. */
    fun attach(code: String, identity: Identity) = save(decode(code), identity)

    fun removeAttached(identity: Identity) {
        runCatching { destination(identity) }.getOrNull()?.delete()
    }

    /** True when Play should stop and explain: a protected game with no license to decrypt it with. Off the main thread. */
    fun blocks(game: Game): Boolean {
        if (game.system != GameSystem.Vita || game.extension != "vpk") return false
        val pack = read(game) ?: return false
        if (!pack.protected || source(pack) != null) return false
        // Installed once already (decrypted then): it plays without the license.
        val fs = EngineFiles.folder(GameSystem.Vita)?.let { File(it, "Vita3K/fs") } ?: return false
        return !File(fs, "ux0/app/${pack.identity.titleId}/eboot.bin").isFile
    }
}
