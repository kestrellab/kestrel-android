package com.samgoldsteinm.kestrellab.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The menus' clicks as a controller or a remote moves through them, as on the iPhone: a short high blip for each move, a
 * brighter one for a choice and a low one for back. Made here, a sine falling away, so there are no sound files. Silent
 * while a game plays, while the device is on silent or vibrate, and with the level at 0 (Prefs.soundLevel). Main thread.
 */
object MenuSounds {
    enum class Cue(val hertz: Double, val milliseconds: Int) { Move(880.0, 35), Confirm(1320.0, 90), Back(520.0, 70) }

    private const val RATE = 44_100
    private val tracks = mutableMapOf<Cue, AudioTrack>()

    /** The last cue that sounded and how many have, for the self-test. */
    var last: Cue? = null
        private set
    var played = 0
        private set

    /** A cue's sound: the blip, loudest at its start and gone by its end. */
    fun samples(cue: Cue): ShortArray {
        val length = RATE * cue.milliseconds / 1000
        return ShortArray(length) { i ->
            val left = (length - i).toFloat() / length
            (sin(2 * PI * cue.hertz * i / RATE) * left * left * 0.22 * Short.MAX_VALUE).roundToInt().toShort()
        }
    }

    fun play(cue: Cue) {
        val level = Prefs.soundLevel
        if (level <= 0f || App.playing != null && !com.samgoldsteinm.kestrellab.emulation.Session.paused) return
        val audio = KestrelApp.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val track = runCatching { tracks.getOrPut(cue) { make(cue) } }.getOrNull() ?: return
        runCatching {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
            track.reloadStaticData()
            track.setVolume(level)
            track.play()
            last = cue
            played++
        }
    }

    private fun make(cue: Cue): AudioTrack {
        val data = samples(cue)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(data.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        track.write(data, 0, data.size)
        return track
    }
}
