package com.samgoldsteinm.kestrellab.emulation

/**
 * What Android wrote when the app's native code crashed (Android 12 and newer give it to the app through
 * ApplicationExitInfo.getTraceInputStream): a "tombstone", in protocol buffers. Only the fields worth reading are decoded,
 * by hand, as AOSP's system/core/debuggerd/proto/tombstone.proto numbers them; everything else is skipped.
 */
data class Tombstone(
    val signal: Int = 0,
    val signalName: String = "",
    val code: Int = 0,
    val codeName: String = "",
    val faultAddress: Long? = null,
    val abortMessage: String = "",
    val causes: List<String> = emptyList(),
    val tid: Int = 0,
    val threadName: String = "",
    val frames: List<Frame> = emptyList(),
) {
    data class Frame(val relPc: Long, val function: String, val offset: Long, val file: String) {
        val library get() = file.substringAfterLast('/')
    }

    /** The library the crash was in: the first of the emulators' or the app's own, else the first of any. */
    val library: String? get() = (frames.firstOrNull { it.library.endsWith("_libretro.so") || it.library.startsWith("libkestrel") } ?: frames.firstOrNull())
        ?.library?.ifEmpty { null }

    /** "SIGSEGV in libdolphin_libretro.so" */
    val short: String get() = listOfNotNull(signalName.ifEmpty { if (signal != 0) "signal $signal" else null }, library?.let { "in $it" }).joinToString(" ")

    /** For the log, as Android's own crash report lays it out. */
    fun readable(maxFrames: Int = 32): String = buildString {
        append("signal $signal ($signalName), code $code ($codeName)")
        faultAddress?.let { append(", fault address 0x%016x".format(it)) }
        append('\n')
        if (abortMessage.isNotEmpty()) append("abort message: ").append(abortMessage.take(1000)).append('\n')
        causes.forEach { append("cause: ").append(it).append('\n') }
        append("crashed thread $tid '$threadName':\n")
        frames.take(maxFrames).forEachIndexed { i, f ->
            append("  #%02d pc %016x  %s".format(i, f.relPc, f.library.ifEmpty { "?" }))
            if (f.function.isNotEmpty()) append(" (").append(f.function).append('+').append(f.offset).append(')')
            append('\n')
        }
        if (frames.size > maxFrames) append("  … ${frames.size - maxFrames} more frames\n")
    }.trimEnd()

    companion object {
        fun decode(bytes: ByteArray): Tombstone {
            var t = Tombstone()
            var tid = 0
            val threads = HashMap<Int, ByteArray>()
            Proto(bytes).forEach { field, wire, value, bytesValue ->
                when (field) {
                    6 -> if (wire == 0) tid = value.toInt()
                    10 -> if (bytesValue != null) t = signal(t, bytesValue)
                    14 -> if (bytesValue != null) t = t.copy(abortMessage = String(bytesValue, Charsets.UTF_8))
                    15 -> if (bytesValue != null) Proto(bytesValue).forEach { f, _, _, b ->
                        if (f == 1 && b != null) t = t.copy(causes = t.causes + String(b, Charsets.UTF_8))
                    }
                    16 -> if (bytesValue != null) {
                        var key = 0
                        var thread: ByteArray? = null
                        Proto(bytesValue).forEach { f, w, v, b -> if (f == 1 && w == 0) key = v.toInt() else if (f == 2) thread = b }
                        thread?.let { threads[key] = it }
                    }
                }
            }
            val crashed = threads[tid] ?: return t.copy(tid = tid)
            var name = ""
            val frames = ArrayList<Frame>()
            Proto(crashed).forEach { f, _, _, b ->
                when (f) {
                    2 -> if (b != null) name = String(b, Charsets.UTF_8)
                    4 -> if (b != null) frames += frame(b)
                }
            }
            return t.copy(tid = tid, threadName = name, frames = frames)
        }

        private fun signal(t: Tombstone, bytes: ByteArray): Tombstone {
            var s = t
            var hasFault = false
            var fault = 0L
            Proto(bytes).forEach { f, w, v, b ->
                when (f) {
                    1 -> if (w == 0) s = s.copy(signal = v.toInt())
                    2 -> if (b != null) s = s.copy(signalName = String(b, Charsets.UTF_8))
                    3 -> if (w == 0) s = s.copy(code = v.toInt())
                    4 -> if (b != null) s = s.copy(codeName = String(b, Charsets.UTF_8))
                    8 -> if (w == 0) hasFault = v != 0L
                    9 -> if (w == 0) fault = v
                }
            }
            return if (hasFault) s.copy(faultAddress = fault) else s
        }

        private fun frame(bytes: ByteArray): Frame {
            var relPc = 0L
            var function = ""
            var offset = 0L
            var file = ""
            Proto(bytes).forEach { f, w, v, b ->
                when (f) {
                    1 -> if (w == 0) relPc = v
                    4 -> if (b != null) function = String(b, Charsets.UTF_8)
                    5 -> if (w == 0) offset = v
                    6 -> if (b != null) file = String(b, Charsets.UTF_8)
                }
            }
            return Frame(relPc, function, offset, file)
        }
    }
}

/** A protocol buffer message's fields, one level deep. Stops quietly at anything it can't read. */
class Proto(private val bytes: ByteArray, private val from: Int = 0, private val until: Int = bytes.size) {
    /** For each field: its number, its wire type, its number value (varints and fixed ones) and, for wire type 2, its bytes. */
    fun forEach(each: (field: Int, wire: Int, value: Long, bytes: ByteArray?) -> Unit) {
        var at = from
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (at < until && shift < 64) {
                val b = bytes[at++].toInt() and 0xff
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b < 0x80) return result
                shift += 7
            }
            return null
        }
        fun fixed(count: Int): Long? {
            if (at + count > until) return null
            var result = 0L
            for (i in count - 1 downTo 0) result = (result shl 8) or (bytes[at + i].toLong() and 0xff)
            at += count
            return result
        }
        while (at < until) {
            val key = varint() ?: return
            val field = (key ushr 3).toInt()
            when (val wire = (key and 7).toInt()) {
                0 -> each(field, wire, varint() ?: return, null)
                1 -> each(field, wire, fixed(8) ?: return, null)
                5 -> each(field, wire, fixed(4) ?: return, null)
                2 -> {
                    val length = varint() ?: return
                    if (length < 0 || length > until - at) return
                    val part = bytes.copyOfRange(at, at + length.toInt())
                    at += length.toInt()
                    each(field, wire, length, part)
                }
                else -> return // groups (3, 4) aren't used by tombstones
            }
        }
    }
}
