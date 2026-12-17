package com.samgoldsteinm.kestrellab.emulation

import android.content.ContentValues
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import java.nio.ByteBuffer
import java.util.Date
import kotlin.math.roundToInt

/**
 * Keep a 30-second replay (Settings › Playing). While a game plays, the host draws its picture again, as shown and with
 * its screen effect but smaller, into the surface of Android's H.264 encoder (host.cpp, Picture::recordFrame), at most 30
 * times a second, and copies what is heard; the AAC encoder takes the sound here. The last half minute of what the two
 * encoders make is kept in memory, starting at a key frame (one a second). Save the last 30 seconds writes it as an MP4
 * to Movies/Kestrel Lab. Off by default, as encoding takes battery; off, none of this runs. Not in online rooms.
 *
 * What was kept stays after the game ends, until the next game starts, so it can still be saved from the quick menu.
 */
object Replay {
    const val FOLDER = "Kestrel Lab"

    /** Seconds a saved replay lasts at most. The self-test makes it shorter, to see the oldest left out. */
    @Volatile var seconds = 30.0
    /** Seconds kept in memory: a little more, so a clip can start at a key frame. */
    private const val KEPT = 32.0

    private class Sample(val data: ByteArray, val time: Long, val key: Boolean)

    /** What the encoders made, kept for saving: the newest last. Guarded by itself. */
    private class Kept(val title: String) {
        val pictures = ArrayDeque<Sample>()
        val sounds = ArrayDeque<Sample>()
        var pictureFormat: MediaFormat? = null
        var soundFormat: MediaFormat? = null
    }

    private var kept: Kept? = null
    private var worker: Thread? = null
    @Volatile private var going = false

    /** Something is kept that can be saved: the pause menu, the shortcut and the quick menu offer it. */
    var held by mutableStateOf(false)
        private set
    /** The game whose play is kept, for the quick menu. */
    var heldTitle by mutableStateOf("")
        private set
    /** The encoders are running for the game being played. */
    var running by mutableStateOf(false)
        private set

    /** The encoder's size for a picture of this shape: about 528 lines, both sides multiples of 16. */
    fun size(aspect: Float): Pair<Int, Int> {
        val shape = aspect.takeIf { it in 0.2f..5f } ?: (4f / 3)
        var height = 528
        var width = (height * shape).roundToInt()
        if (width > 960) {
            width = 960
            height = (width / shape).roundToInt()
        }
        return (width / 16 * 16).coerceAtLeast(160) to (height / 16 * 16).coerceAtLeast(160)
    }

    /** Where a saved clip starts: the first key frame no more than `seconds` before the newest picture, else the first one. */
    fun firstKept(times: LongArray, keys: BooleanArray, seconds: Double): Int {
        if (times.isEmpty()) return -1
        val from = times.last() - (seconds * 1e6).toLong()
        val first = times.indices.firstOrNull { keys[it] && times[it] >= from }
        return first ?: times.indices.firstOrNull { keys[it] } ?: -1
    }

    /** Starts keeping this game's play, dropping what was kept before. Off the main thread, after the game has started. */
    fun start(game: Game) {
        stop()
        synchronized(this) {
            kept = null
        }
        held = false
        val (width, height) = size(Native.aspect())
        val video = runCatching { encoder(width, height) }.getOrNull() ?: runCatching { encoder(640, 480) }.getOrNull()
            ?: return AppLog.write("replay", "no H.264 encoder would take the replay's picture")
        val surface = video.second
        if (!Native.record(surface, video.third.first, video.third.second)) {
            AppLog.write("replay", "the game's picture can't be drawn into the encoder")
            video.first.release()
            surface.release()
            return
        }
        val rate = Native.recordRate().takeIf { it > 0 } ?: 48000
        val audio = runCatching {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        }.onFailure { AppLog.write("replay", "no AAC encoder: ${it.message}; the replay has no sound") }.getOrNull()
        val into = Kept(game.title)
        synchronized(this) { kept = into }
        heldTitle = game.title
        going = true
        running = true
        AppLog.write("replay", "keeping the last ${KEPT.toInt()} s at ${video.third.first}x${video.third.second}" + if (audio != null) ", sound at $rate Hz" else "")
        worker = Thread({ work(into, video.first, surface, audio, rate) }, "replay").apply { start() }
    }

    private fun encoder(width: Int, height: Int): Triple<MediaCodec, Surface, Pair<Int, Int>> {
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, (width * height * 30 * 0.15).toInt())
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            return Triple(codec, surface, width to height)
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    /** Stops the encoders; what they made stays to be saved. From any thread. */
    fun stop() {
        val thread = worker ?: return
        worker = null
        going = false
        thread.join(3000)
        running = false
    }

    /** The setting turned off: nothing is kept any more. */
    fun drop() {
        stop()
        synchronized(this) { kept = null }
        held = false
    }

    /** The replay's own thread: the sound to its encoder, what both make into memory, until [stop]. */
    private fun work(into: Kept, video: MediaCodec, surface: Surface, audio: MediaCodec?, rate: Int) {
        val pcm = ShortArray(rate / 5 * 2)
        val info = MediaCodec.BufferInfo()
        val base = Native.recordClock()
        var fed = 0L // sound frames given to the encoder
        var lastKey = base
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(java.nio.ByteOrder.nativeOrder())
        try {
            while (going) {
                val clock = Native.recordClock()
                if (audio != null) {
                    var count = Native.recordSound(pcm)
                    // Kept in step with the picture's clock: a gap (the game slowed) is filled with silence, too much
                    // (fast-forward) loses its oldest.
                    val due = ((clock - base) * rate).toLong()
                    val behind = due - (fed + count)
                    if (behind > rate / 7) fed += feed(audio, ShortArray(((behind - rate / 20) * 2).toInt()), base, fed, rate)
                    val ahead = fed + count - due
                    var skip = 0
                    if (ahead > rate / 7) {
                        skip = (ahead - rate / 20).toInt().coerceAtMost(count)
                        count -= skip
                    }
                    if (count > 0) {
                        bytes.clear()
                        bytes.asShortBuffer().put(pcm, skip * 2, count * 2)
                        fed += feedBytes(audio, bytes.array(), count * 4, base, fed, rate)
                    }
                    drain(audio, info, into, picture = false)
                }
                if (drain(video, info, into, picture = true)) lastKey = clock
                // A key frame a second, whatever the encoder counts by: a clip starts at one.
                if (clock - lastKey > 1.1) {
                    runCatching { video.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
                    lastKey = clock
                }
                Thread.sleep(15)
            }
        } catch (e: Exception) {
            AppLog.write("replay", "stopped: ${e.message}")
        } finally {
            Native.record(null, 0, 0)
            runCatching { video.stop() }
            video.release()
            surface.release()
            runCatching { audio?.stop() }
            audio?.release()
        }
    }

    /** Silence or sound into the AAC encoder, as much as it takes now; how many frames went in. */
    private fun feed(codec: MediaCodec, samples: ShortArray, base: Double, fed: Long, rate: Int): Long {
        val bytes = ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.nativeOrder())
        bytes.asShortBuffer().put(samples)
        return feedBytes(codec, bytes.array(), samples.size * 2, base, fed, rate)
    }

    private fun feedBytes(codec: MediaCodec, data: ByteArray, length: Int, base: Double, fed: Long, rate: Int): Long {
        var given = 0
        while (given < length) {
            val index = codec.dequeueInputBuffer(5_000)
            if (index < 0) break
            val buffer = codec.getInputBuffer(index) ?: break
            buffer.clear()
            val part = minOf(buffer.remaining() / 4 * 4, length - given)
            buffer.put(data, given, part)
            val time = ((base + (fed + given / 4) / rate.toDouble()) * 1e6).toLong()
            codec.queueInputBuffer(index, 0, part, time, 0)
            given += part
        }
        return (given / 4).toLong()
    }

    /** What an encoder has made, into memory; true if a key frame came. */
    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, into: Kept, picture: Boolean): Boolean {
        var key = false
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(this) { if (picture) into.pictureFormat = codec.outputFormat else into.soundFormat = codec.outputFormat }
                continue
            }
            if (index < 0) return key
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val data = ByteArray(info.size)
                buffer.position(info.offset)
                buffer.get(data)
                val sample = Sample(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                key = key || sample.key
                synchronized(this) {
                    val list = if (picture) into.pictures else into.sounds
                    // Out of order (a picture drawn while the game was paused): left out.
                    if (list.isEmpty() || sample.time > list.last().time) list.addLast(sample)
                    trim(into)
                }
                if (picture && !held) held = true
            }
            codec.releaseOutputBuffer(index, false)
        }
    }

    /** The oldest go, a key frame's worth at a time, once more than [KEPT] seconds are kept. */
    private fun trim(into: Kept) {
        val pictures = into.pictures
        val newest = pictures.lastOrNull()?.time ?: return
        while (true) {
            val second = pictures.withIndex().firstOrNull { it.index > 0 && it.value.key }?.index ?: break
            if (pictures[second].time > newest - (KEPT * 1e6).toLong()) break
            repeat(second) { pictures.removeFirst() }
        }
        val first = pictures.first().time
        while (into.sounds.isNotEmpty() && into.sounds.first().time < first - 200_000) into.sounds.removeFirst()
    }

    /** What is kept, in words, for the self-test: pictures, key frames, pieces of sound and the picture's format. */
    fun describe(): String = synchronized(this) {
        val now = kept ?: return "nothing"
        "${now.pictures.size} pictures (${now.pictures.count { it.key }} key frames), ${now.sounds.size} pieces of sound, ${now.pictureFormat}"
    }

    /** How long what is kept lasts now, in seconds, for the self-test. */
    fun keptSeconds(): Double = synchronized(this) {
        val pictures = kept?.pictures ?: return 0.0
        if (pictures.size < 2) 0.0 else (pictures.last().time - pictures.first().time) / 1e6
    }

    /**
     * The last [seconds] of what is kept, as an MP4 in Movies/Kestrel Lab; what happened, in words for the player. Off the
     * main thread. The encoders go on meanwhile.
     */
    fun save(): String {
        val (title, pictures, sounds, formats) = synchronized(this) {
            val now = kept ?: return "There's no replay yet. Turn on Keep a 30-second replay in Settings › Playing."
            Snapshot(now.title, now.pictures.toList(), now.sounds.toList(), now.pictureFormat to now.soundFormat)
        }
        val (pictureFormat, soundFormat) = formats
        if (pictures.isEmpty() || pictureFormat == null) return "There's nothing to save yet. Play for a moment first."
        val start = firstKept(LongArray(pictures.size) { pictures[it].time }, BooleanArray(pictures.size) { pictures[it].key }, seconds)
        if (start < 0) return "There's nothing to save yet. Play for a moment first."
        val shown = pictures.subList(start, pictures.size)
        val from = shown.first().time
        val to = shown.last().time
        val heard = if (soundFormat == null) emptyList() else sounds.filter { it.time in from..to }
        val resolver = KestrelApp.context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, Screenshots.name(title, Date()).removeSuffix(".png") + ".mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
            ?: return "The replay couldn't be saved: the device's videos can't be written to now."
        val written = runCatching {
            resolver.openFileDescriptor(uri, "rw")!!.use { file ->
                val muxer = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val picture = muxer.addTrack(pictureFormat)
                    val sound = if (heard.isNotEmpty()) muxer.addTrack(soundFormat!!) else -1
                    muxer.start()
                    val info = MediaCodec.BufferInfo()
                    // Both in time order, as a player reads them.
                    var p = 0
                    var s = 0
                    while (p < shown.size || s < heard.size) {
                        val takePicture = s >= heard.size || (p < shown.size && shown[p].time <= heard[s].time)
                        val sample = if (takePicture) shown[p++] else heard[s++]
                        info.set(0, sample.data.size, sample.time - from, if (sample.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        muxer.writeSampleData(if (takePicture) picture else sound, ByteBuffer.wrap(sample.data), info)
                    }
                    muxer.stop()
                } finally {
                    muxer.release()
                }
            }
            true
        }.onFailure { AppLog.write("replay", "not saved: ${it.message}") }.getOrDefault(false)
        if (!written) {
            runCatching { resolver.delete(uri, null, null) }
            return "The replay couldn't be saved. Check the free space."
        }
        runCatching { resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null) }
        val length = ((to - from) / 1e6).roundToInt()
        AppLog.write("replay", "saved $length s: ${shown.size} pictures, ${heard.size} pieces of sound")
        return "Saved the last $length seconds to Movies › $FOLDER."
    }

    private data class Snapshot(val title: String, val pictures: List<Sample>, val sounds: List<Sample>, val formats: Pair<MediaFormat?, MediaFormat?>)
}
