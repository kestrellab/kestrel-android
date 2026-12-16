package com.samgoldsteinm.kestrellab.library

import com.samgoldsteinm.kestrellab.emulation.Native

/**
 * The iPhone app's 3DS decryption library (cpp/n3ds-crypto, through cpp/n3ds_jni.cpp). It reads every key by name from
 * the player's own aes_keys.txt and seeds from their own seeddb.bin; nothing key-like is built in or fetched.
 */
object N3dsCrypto {
    init { Native.hashCode() } // loads libkestrelhost

    // The library's statuses (n3ds_crypto.h).
    const val OK = 0
    const val IO = 2
    const val NO_MEMORY = 3
    const val KEYS_FILE = 4
    const val MISSING_KEY = 5
    const val NEEDS_SEED = 6
    const val UNSUPPORTED = 7
    const val NO_SPACE = 8
    const val CORRUPT = 9
    const val CANCELLED = 10

    const val FORMAT_NCSD = 1L
    const val FORMAT_NCCH = 2L
    const val FORMAT_CIA = 3L

    /** Asked about every 2 MB: true stops (an in-place run continues later where it stopped). */
    fun interface Progress { fun step(done: Long, total: Long): Boolean }

    @JvmStatic private external fun inspect(path: String): LongArray?
    @JvmStatic private external fun missingKeys(text: String): Array<String>
    @JvmStatic private external fun decrypt(path: String, out: String?, mode: Int, keys: String, seeds: String?, progress: Progress?): Array<String>
    @JvmStatic external fun hardwareAes(): Boolean
    /** Debug builds only: a synthetic game encrypted with made-up test keys (0 when made). */
    @JvmStatic external fun makeTestGame(kind: Int, encrypted: String, plain: String, cxi: String?, keys: String, seeddb: String?): Int

    class Info(val format: Long, val encrypted: Boolean, val usesSeed: Boolean, val partly: Boolean, val titleId: Long) {
        val cia get() = format == FORMAT_CIA
    }

    /** What a file is, or null when it isn't a 3DS game file the library can read. `path` may be /proc/self/fd/N. */
    fun info(path: String): Info? = inspect(path)?.let { Info(it[0], it[1] != 0L, it[2] != 0L, it[3] != 0L, it[4]) }

    /** Why a run stopped: the library's status and its own (technical, English) message. */
    class Failure(val status: Int, val detail: String) : Exception(detail)

    /** The names of keys encrypted games may need that the text lacks (empty when complete). Throws Failure when it isn't a keys file. */
    fun missing(text: String): List<String> {
        val (status, message) = missingKeys(text).let { it[0].toInt() to it[1] }
        if (status != OK) throw Failure(status, message)
        return message.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** In place (`out` null), or a .cia into `out`: the decrypted .cia, or with [program] only its game, a .cxi. Throws Failure. */
    fun run(path: String, out: String?, program: Boolean, keys: String, seeds: String?, progress: Progress?) {
        val mode = if (out == null) -1 else if (program) 1 else 0
        val (status, message) = decrypt(path, out, mode, keys, seeds, progress).let { it[0].toInt() to it[1] }
        if (status != OK) throw Failure(status, message)
    }
}
