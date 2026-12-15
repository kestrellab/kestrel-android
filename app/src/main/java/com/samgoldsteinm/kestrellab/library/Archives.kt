package com.samgoldsteinm.kestrellab.library

import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.PasswordRequiredException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.archivers.zip.ZipShort
import org.apache.commons.compress.archivers.zip.ZipUtil
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import java.util.zip.CRC32
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Archives a game, a texture pack or saves may come in, unpacked to a folder: zip (with a password too), 7z (with a
 * password too), tar, and tar or a single file packed with gzip, xz or bzip2. Each is read as it goes and written
 * straight to disk, so one of many gigabytes never sits in memory; the space left is watched as it is written.
 *
 * 7z, tar and the packers are read by Apache Commons Compress and XZ for Java, both pure Java and built from their source
 * at the version in build.gradle.kts. Commons Compress doesn't read 7z's PPMd or BCJ2 packing (7-Zip uses neither unless
 * asked), which is said in words when it is met. RAR isn't read: unrar's licence doesn't fit GPL-3.0, and the free
 * readers there are (libarchive's) are native code that would have to be built into the app first. [RAR_WORDS] says so.
 *
 * Plain Kotlin, no Android: the unit tests run it on archives they make.
 */
object Archives {
    enum class Kind(val label: String) { Zip("zip"), SevenZip("7z"), Tar("tar"), Gzip("gzip"), Xz("xz"), Bzip2("bzip2"), Rar("RAR") }

    /** Why RAR is left out, for the player. */
    const val RAR_WORDS = "Kestrel Lab can't open RAR files. Unpack it with another app, then add what was inside."

    /** Endings of archives, which are looked into when added. */
    val endings = setOf("zip", "7z", "rar", "tar", "gz", "tgz", "xz", "txz", "bz2", "tbz", "tbz2")

    /** What a file is, from its first bytes (262 of them say tar) or else its name. Null when it isn't an archive. */
    fun kind(name: String, head: ByteArray): Kind? {
        fun starts(vararg bytes: Int) = head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
        when {
            starts(0x50, 0x4B, 0x03, 0x04) || starts(0x50, 0x4B, 0x05, 0x06) -> return Kind.Zip
            starts(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> return Kind.SevenZip
            starts(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> return Kind.Rar
            starts(0x1F, 0x8B) -> return Kind.Gzip
            starts(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) -> return Kind.Xz
            starts(0x42, 0x5A, 0x68) && name.substringAfterLast('.', "").lowercase() in setOf("bz2", "tbz", "tbz2") -> return Kind.Bzip2
            head.size >= 262 && String(head, 257, 5, Charsets.ISO_8859_1) == "ustar" -> return Kind.Tar
        }
        // A game's own data that only happens to start like an archive (a .bin, a .iso) isn't one: only the name decides then.
        if (head.isNotEmpty()) return null
        return when (name.substringAfterLast('.', "").lowercase()) {
            "zip" -> Kind.Zip
            "7z" -> Kind.SevenZip
            "rar" -> Kind.Rar
            "tar" -> Kind.Tar
            "gz", "tgz" -> Kind.Gzip
            "xz", "txz" -> Kind.Xz
            "bz2", "tbz", "tbz2" -> Kind.Bzip2
            else -> null
        }
    }

    /** It needs a password: none was given (`wrong` false), or the one given doesn't open it. */
    class Locked(val wrong: Boolean) : IOException(if (wrong) "That password doesn't open it." else "It needs a password.")

    /** Something about it the player should hear, in words for them. */
    class Problem(message: String) : IOException(message)

    /** There wasn't room for it. `needed`: what it would take in all, when known, else 0. */
    class Full(val needed: Long) : IOException("There isn't enough space to unpack it.")

    /** Where it is read from: from the start as a stream, and, for zip and 7z, as a channel that can move about in it. */
    class Source(val size: Long, val channel: (() -> SeekableByteChannel)?, val stream: () -> InputStream) {
        companion object {
            fun of(file: File) = Source(file.length(), { java.nio.file.Files.newByteChannel(file.toPath()) }, { file.inputStream() })
        }
    }

    /** What went in: the paths written, below the folder, with `/` between folders; and how many bytes. */
    class Unpacked(val files: List<String>, val bytes: Long)

    /** How it is going: bytes so far and in all (0 when not known), and whether to go on. */
    class Watch(val room: () -> Long = { Long.MAX_VALUE }, val margin: Long = 0, val going: () -> Boolean = { true },
                val progress: (done: Long, total: Long) -> Unit = { _, _ -> })

    /** The total size of what is in a zip or 7z, read from its list without unpacking; null for the others. */
    fun size(source: Source, kind: Kind, password: String?): Long? = when (kind) {
        Kind.SevenZip -> sevenZip(source, password).use { file -> file.entries.filter { !it.isDirectory && it.hasStream() }.sumOf { it.size.coerceAtLeast(0) } }
        Kind.Zip -> zip(source).use { file -> file.entries.asSequence().filter { !it.isDirectory }.sumOf { it.size.coerceAtLeast(0) } }
        else -> null
    }

    /** Whether any of a zip's files has a password. */
    fun zipLocked(source: Source): Boolean = zip(source).use { file -> file.entries.asSequence().any { it.generalPurposeBit.usesEncryption() } }

    /**
     * Unpacks `source` into `into`, which it makes. `name`: the archive's own, which a single packed file ("game.iso.gz")
     * is named after. Throws [Locked], [Problem], [Full], or IOException when it can't be read; what was written stays
     * for the caller to clear away.
     */
    fun unpack(source: Source, kind: Kind, name: String, into: File, password: String?, watch: Watch = Watch()): Unpacked {
        into.mkdirs()
        val writer = Writer(into, watch)
        when (kind) {
            Kind.Zip -> unzip(source, password, writer)
            Kind.SevenZip -> un7z(source, password, writer)
            Kind.Tar -> counted(source, writer) { untar(it, writer) }
            Kind.Gzip, Kind.Xz, Kind.Bzip2 -> counted(source, writer) { raw -> unpackStream(kind, raw, name, writer) }
            Kind.Rar -> throw Problem(RAR_WORDS)
        }
        return Unpacked(writer.files, writer.bytes)
    }

    // ---- Writing ---------------------------------------------------------------------------------------------------

    private const val MOST_FILES = 100_000
    private const val CHECK_EVERY = 64L shl 20

    /** Each file in its place below `into`, and never outside it; the space left looked at every 64 MB. */
    private class Writer(val into: File, val watch: Watch) {
        val files = mutableListOf<String>()
        var bytes = 0L
        var total = 0L
        /** For the stream kinds: how far into the archive itself, which is all that is known of how far there is to go. */
        var read: (() -> Long)? = null
        private var checked = 0L
        private val buffer = ByteArray(1 shl 16)

        fun write(path: String, input: InputStream, expected: Long = -1) {
            val clean = safePath(path) ?: return
            if (files.size >= MOST_FILES) throw Problem("It has more than ${"%,d".format(MOST_FILES)} files in it, more than any game.")
            if (expected > 0 && expected > watch.room() - watch.margin) throw Full(expected)
            val target = File(into, clean)
            target.parentFile?.mkdirs()
            try {
                target.outputStream().use { out ->
                    while (true) {
                        if (!watch.going()) throw java.util.concurrent.CancellationException("stopped")
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        bytes += count
                        if (bytes - checked >= CHECK_EVERY) {
                            checked = bytes
                            if (watch.room() < watch.margin) throw Full(total)
                        }
                        watch.progress(read?.invoke() ?: bytes, total)
                    }
                }
            } catch (e: IOException) {
                // A full disk says so in many ways; a little room left means that was it.
                if (e !is Full && e !is Locked && e !is Problem && watch.room() < (1L shl 20) + watch.margin) throw Full(total)
                throw e
            }
            files += clean
        }

        fun folder(path: String) { safePath(path)?.let { File(into, it).mkdirs() } }
    }

    /** A name in an archive as a path below the folder: no way up or out, and no signs a memory card can't take. */
    fun safePath(name: String): String? {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { part -> part.map { if (it in ":*?\"<>|" || it.code < 32) '-' else it }.joinToString("").trimEnd('.', ' ') }
            .filter { it.isNotEmpty() }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }

    // ---- Zip -------------------------------------------------------------------------------------------------------

    private fun zip(source: Source): ZipFile {
        val channel = source.channel ?: throw Problem("This zip has to be on this device to be opened.")
        return try { ZipFile.builder().setSeekableByteChannel(channel()).get() } catch (e: IOException) { throw Problem("This zip can't be opened: it may be damaged or incomplete.") }
    }

    private fun unzip(source: Source, password: String?, writer: Writer) = zip(source).use { file ->
        val entries = file.entriesInPhysicalOrder.toList()
        writer.total = entries.filter { !it.isDirectory }.sumOf { it.size.coerceAtLeast(0) }
        var first = true
        for (entry in entries) {
            if (entry.isDirectory) { writer.folder(entry.name); continue }
            val locked = entry.generalPurposeBit.usesEncryption()
            if (locked && password.isNullOrEmpty()) throw Locked(false)
            if (!locked && !file.canReadEntryData(entry)) throw Problem("This zip uses a kind of packing Kestrel Lab can't open. Unpack it with another app first.")
            val input = if (locked) ZipLock.open(file, entry, password!!, first) else file.getInputStream(entry)
            input.use { writer.write(entry.name, it, entry.size) }
            if (locked) first = false
        }
    }

    /**
     * Zips with a password: the old ZipCrypto and WinZip's AES. Each is undone as it is read, then unpacked as usual.
     * A wrong password is found from the check bytes, or, for the old kind, from the first file's checksum.
     */
    internal object ZipLock {
        private val AES = ZipShort(0x9901)

        fun open(file: ZipFile, entry: ZipArchiveEntry, password: String, first: Boolean): InputStream {
            val raw = BufferedInputStream(file.getRawInputStream(entry), 1 shl 16)
            val aes = entry.getExtraField(AES)
            return if (entry.method == 99 || aes != null) openAes(raw, entry, password, aes?.localFileDataData ?: aes?.centralDirectoryData ?: ByteArray(0))
                else openOld(raw, entry, password, first)
        }

        private fun method(input: InputStream, method: Int): InputStream = when (method) {
            0 -> input
            8 -> InflaterInputStream(input, Inflater(true), 1 shl 16)
            else -> throw Problem("This zip uses a kind of packing Kestrel Lab can't open with a password. Unpack it with another app first.")
        }

        // The old kind (ZipCrypto), as PKWARE's APPNOTE describes it.
        private val table = IntArray(256) { n -> var c = n; repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }; c }
        private fun crc(c: Int, b: Int) = table[(c xor b) and 0xff] xor (c ushr 8)

        class Keys(password: ByteArray) {
            private var k0 = 0x12345678
            private var k1 = 0x23456789
            private var k2 = 0x34567890
            init { password.forEach { update(it.toInt() and 0xff) } }
            fun update(b: Int) {
                k0 = crc(k0, b)
                k1 = (k1 + (k0 and 0xff)) * 134775813 + 1
                k2 = crc(k2, k1 ushr 24)
            }
            private fun stream(): Int { val t = (k2 or 2) and 0xffff; return ((t * (t xor 1)) ushr 8) and 0xff }
            fun decrypt(b: Int): Int = (b xor stream()).also(::update)
            fun encrypt(b: Int): Int = (b xor stream()).also { update(b) }
        }

        private fun openOld(raw: InputStream, entry: ZipArchiveEntry, password: String, first: Boolean): InputStream {
            val keys = Keys(password.toByteArray(Charsets.UTF_8))
            var last = 0
            repeat(12) { last = keys.decrypt(raw.read().also { if (it < 0) throw Problem("This zip is damaged.") }) }
            val byCrc = ((entry.crc ushr 24) and 0xff).toInt()
            val byTime = ZipUtil.toDosTime(entry.time)[1].toInt() and 0xff
            if (last != byCrc && !(entry.generalPurposeBit.usesDataDescriptor() && last == byTime)) throw Locked(true)
            val plain = object : FilterInputStream(raw) {
                override fun read(): Int = super.read().let { if (it < 0) it else keys.decrypt(it) }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    val count = super.read(b, off, len)
                    for (i in off until off + maxOf(count, 0)) b[i] = keys.decrypt(b[i].toInt() and 0xff).toByte()
                    return count
                }
            }
            return Checked(method(plain, entry.method), entry.crc, if (first) Locked(true) else Problem("A file in this zip is damaged."))
        }

        // WinZip's AES (AE-1 and AE-2): PBKDF2 with SHA-1 for the keys, AES counting up from 1, low byte first.
        private fun openAes(raw: InputStream, entry: ZipArchiveEntry, password: String, extra: ByteArray): InputStream {
            if (extra.size < 7) throw Problem("This zip's password protection isn't one Kestrel Lab knows.")
            val strength = extra[4].toInt()
            if (strength !in 1..3) throw Problem("This zip's password protection isn't one Kestrel Lab knows.")
            val version = (extra[0].toInt() and 0xff) or (extra[1].toInt() and 0xff shl 8)
            val method = (extra[5].toInt() and 0xff) or (extra[6].toInt() and 0xff shl 8)
            val keyLength = 8 + 8 * strength
            val salt = ByteArray(4 + 4 * strength).also { readFully(raw, it) }
            val check = ByteArray(2).also { readFully(raw, it) }
            val keys = pbkdf2(password.toByteArray(Charsets.UTF_8), salt, 1000, 2 * keyLength + 2)
            if (keys[2 * keyLength] != check[0] || keys[2 * keyLength + 1] != check[1]) throw Locked(true)
            val length = entry.compressedSize - salt.size - 2 - 10
            if (length < 0) throw Problem("This zip is damaged.")
            val counter = Counter(keys.copyOfRange(0, keyLength))
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(keys, keyLength, keyLength, "HmacSHA1")) }
            val plain = object : InputStream() {
                var left = length
                override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left <= 0) {
                        if (left == 0L) { left = -1; val code = ByteArray(10).also { readFully(raw, it) }; if (!mac.doFinal().copyOf(10).contentEquals(code)) throw Problem("A file in this zip is damaged.") }
                        return -1
                    }
                    val count = raw.read(b, off, minOf(len.toLong(), left).toInt())
                    if (count < 0) throw Problem("This zip is damaged.")
                    mac.update(b, off, count)
                    counter.apply(b, off, count)
                    left -= count
                    return count
                }
                override fun close() = raw.close()
            }
            val inner = method(plain, method)
            return if (version == 1) Checked(inner, entry.crc, Problem("A file in this zip is damaged.")) else inner
        }

        private fun readFully(input: InputStream, into: ByteArray) {
            var got = 0
            while (got < into.size) { val n = input.read(into, got, into.size - got); if (n < 0) throw Problem("This zip is damaged."); got += n }
        }

        /** PBKDF2 with HMAC-SHA1, as WinZip makes its keys. The password is never empty here. */
        fun pbkdf2(password: ByteArray, salt: ByteArray, rounds: Int, length: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(password, "HmacSHA1")) }
            val out = ByteArray(length)
            var block = 1
            var at = 0
            while (at < length) {
                mac.update(salt)
                mac.update(byteArrayOf((block ushr 24).toByte(), (block ushr 16).toByte(), (block ushr 8).toByte(), block.toByte()))
                var u = mac.doFinal()
                val t = u.copyOf()
                repeat(rounds - 1) { u = mac.doFinal(u); for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte() }
                t.copyInto(out, at, 0, minOf(t.size, length - at))
                at += t.size
                block++
            }
            return out
        }

        /** AES in WinZip's counting order: a 16-byte number from 1, its lowest byte first. Undoing is the same as doing. */
        class Counter(key: ByteArray) {
            private val cipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
            private val number = ByteArray(16)
            private var pad = ByteArray(16)
            private var used = 16
            fun apply(b: ByteArray, off: Int, len: Int) {
                for (i in off until off + len) {
                    if (used == 16) {
                        var k = 0
                        while (k < 16) { number[k] = (number[k] + 1).toByte(); if (number[k] != 0.toByte()) break; k++ }
                        pad = cipher.doFinal(number)
                        used = 0
                    }
                    b[i] = (b[i].toInt() xor pad[used++].toInt()).toByte()
                }
            }
        }
    }

    /** Checks the CRC-32 at the end; `wrong` is what a mismatch throws. */
    private class Checked(input: InputStream, private val expected: Long, private val wrong: IOException) : FilterInputStream(input) {
        private val crc = CRC32()
        private var done = false
        override fun read(): Int = super.read().also { if (it >= 0) crc.update(it) else finish() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = try {
            super.read(b, off, len).also { if (it > 0) crc.update(b, off, it) else if (it < 0) finish() }
        } catch (e: java.util.zip.ZipException) { throw wrong }
        private fun finish() { if (!done) { done = true; if (crc.value != expected) throw wrong } }
    }

    // ---- 7z --------------------------------------------------------------------------------------------------------

    /** The most memory 7z's unpacking may take: past it, a 7z made with a very large dictionary is turned down in words. */
    var sevenZipMemory: Long = Runtime.getRuntime().maxMemory() / 5 * 3

    private fun sevenZip(source: Source, password: String?): SevenZFile {
        val channel = source.channel ?: throw Problem("This 7z has to be on this device to be opened.")
        return try {
            SevenZFile.builder().setSeekableByteChannel(channel()).setMaxMemoryLimitKiB((sevenZipMemory / 1024).coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
                .apply { if (!password.isNullOrEmpty()) setPassword(password.toCharArray()) }.get()
        } catch (e: PasswordRequiredException) {
            throw Locked(false)
        } catch (e: MemoryLimitException) {
            throw Problem(MEMORY_WORDS)
        } catch (e: IOException) {
            // With a password, a list that can't be read is the password's fault: the list itself is locked.
            if (!password.isNullOrEmpty()) throw Locked(true)
            throw Problem("This 7z can't be opened: it may be damaged or incomplete.")
        } catch (e: OutOfMemoryError) {
            throw if (!password.isNullOrEmpty()) Locked(true) else Problem(MEMORY_WORDS)
        } catch (e: RuntimeException) {
            // A list undone with the wrong password is nonsense, which may fail in any way.
            throw if (!password.isNullOrEmpty()) Locked(true) else Problem("This 7z can't be opened: it may be damaged or incomplete.")
        }
    }

    private const val MEMORY_WORDS = "This 7z was packed in a way that needs more memory to unpack than this device can give Kestrel Lab. Unpack it with another app first."
    private const val METHOD_WORDS = "This 7z was packed in a way Kestrel Lab can't open (PPMd or BCJ2, which 7-Zip only uses when asked). " +
        "Unpack it with another app, or pack it again with 7-Zip's usual settings."

    private fun un7z(source: Source, password: String?, writer: Writer) = sevenZip(source, password).use { file ->
        val entries = file.entries.toList()
        writer.total = entries.filter { !it.isDirectory && it.hasStream() }.sumOf { it.size.coerceAtLeast(0) }
        val locked = entries.any { entry -> entry.contentMethods?.any { it.method == SevenZMethod.AES256SHA256 } == true }
        if (locked && password.isNullOrEmpty()) throw Locked(false)
        var first = true
        while (true) {
            val entry = try { file.nextEntry } catch (e: Exception) { throw sevenZipProblem(e, password, first) } ?: break
            if (entry.isDirectory) { writer.folder(entry.name ?: continue); continue }
            if (entry.isAntiItem) continue
            val name = entry.name ?: continue
            val input = object : InputStream() {
                override fun read(): Int = try { file.read() } catch (e: Exception) { throw sevenZipProblem(e, password, first) }
                override fun read(b: ByteArray, off: Int, len: Int): Int = try { file.read(b, off, len) } catch (e: Exception) { throw sevenZipProblem(e, password, first) }
            }
            if (!entry.hasStream()) { writer.write(name, InputStream.nullInputStream()); continue }
            writer.write(name, input, entry.size)
            first = false
        }
    }

    private fun sevenZipProblem(e: Exception, password: String?, first: Boolean): Exception = when {
        e is java.util.concurrent.CancellationException -> e
        e is Full || e is Problem || e is Locked -> e
        e is PasswordRequiredException -> Locked(false)
        e is MemoryLimitException -> Problem(MEMORY_WORDS)
        e.message.orEmpty().contains("Unsupported compression method") -> Problem(METHOD_WORDS)
        !password.isNullOrEmpty() && first -> Locked(true)
        else -> Problem("This 7z is damaged or incomplete, and can't be unpacked.")
    }

    // ---- tar, gzip, xz, bzip2 --------------------------------------------------------------------------------------

    /** Counts how far into the archive the reading is, which is the only measure of progress a stream has. */
    private fun counted(source: Source, writer: Writer, use: (InputStream) -> Unit) {
        writer.total = source.size
        var at = 0L
        writer.read = { at }
        val raw = object : FilterInputStream(BufferedInputStream(source.stream(), 1 shl 16)) {
            override fun read(): Int = super.read().also { if (it >= 0) at++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) at += it }
        }
        raw.use(use)
    }

    private fun untar(input: InputStream, writer: Writer) {
        val tar = TarArchiveInputStream(input)
        while (true) {
            val entry = tar.nextEntry ?: break
            when {
                entry.isDirectory -> writer.folder(entry.name)
                entry.isFile -> writer.write(entry.name, tar, entry.size)
            }
        }
    }

    private fun unpackStream(kind: Kind, raw: InputStream, name: String, writer: Writer) {
        val unpacked = try {
            BufferedInputStream(when (kind) {
                Kind.Gzip -> GzipCompressorInputStream(raw, true)
                Kind.Xz -> XZInputStream(raw, (sevenZipMemory / 1024).coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
                else -> BZip2CompressorInputStream(raw, true)
            }, 1 shl 16)
        } catch (e: org.tukaani.xz.MemoryLimitException) {
            throw Problem("This file was packed in a way that needs more memory to unpack than this device can give Kestrel Lab.")
        } catch (e: IOException) {
            throw Problem("This ${kind.label} file can't be opened: it may be damaged or incomplete.")
        }
        // A tar inside, or a single file: "game.iso.gz" is "game.iso", "game.tgz" a tar.
        unpacked.mark(1024)
        val head = ByteArray(512)
        var got = 0
        while (got < head.size) { val n = unpacked.read(head, got, head.size - got); if (n < 0) break; got += n }
        unpacked.reset()
        if (got >= 262 && String(head, 257, 5, Charsets.ISO_8859_1) == "ustar" || got == 512 && TarArchiveInputStream.matches(head, got)) return untar(unpacked, writer)
        val ending = name.substringAfterLast('.', "").lowercase()
        val inner = when (ending) {
            "tgz", "txz", "tbz", "tbz2" -> name.substringBeforeLast('.') + ".tar"
            "gz", "xz", "bz2" -> name.substringBeforeLast('.')
            else -> name
        }.ifEmpty { "unpacked" }
        writer.write(inner, unpacked)
    }
}
