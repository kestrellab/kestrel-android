package com.samgoldsteinm.kestrellab.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** A song of the player's, copied into the app so it keeps working when the original moves. */
data class Song(val id: String, val name: String, val file: String) {
    val choice get() = Music.SONG + id
}

/**
 * Music in the menus: one of the built-in tracks, or a song of the player's. Quiet while a game is on screen, while
 * another app plays music, while the device is on silent and while Kestrel Lab is out of sight. Main thread only.
 */
object Music {
    const val SONG = "song:"
    const val LIMIT = 3
    private val ENDINGS = setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac")
    private val folder get() = File(KestrelApp.context.filesDir, "Menu Music").apply { mkdirs() }
    private val audio get() = KestrelApp.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    // Not "media": that is how other apps' music is told from this.
    private val ours: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    var songs by mutableStateOf(emptyList<Song>())
        private set
    /** The song being tried in Settings. */
    var trying by mutableStateOf<String?>(null)
        private set
    private var visible by mutableStateOf(false)
    private var others by mutableStateOf(false)
    private var silent by mutableStateOf(false)
    private var ending: Job? = null
    private var watching = false

    /** What is sounding now, for the self-test. */
    var sounding: String? = null
        private set

    private data class Wanted(val choice: String, val level: Float)

    private val wanted: Wanted?
        get() {
            if (!visible || silent || App.playing != null) return null
            trying?.let { return Wanted(SONG + it, maxOf(Prefs.musicLevel, 0.5f)) }
            if (!Prefs.music || others) return null
            return Wanted(Prefs.musicTrack, Prefs.musicLevel)
        }

    fun foreground() {
        look()
        visible = true
        if (watching) return
        watching = true
        songs = read()
        audio.registerAudioPlaybackCallback(object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) = look()
        }, null)
        KestrelApp.scope.launch {
            var player: Player? = null
            var choice: String? = null
            snapshotFlow { wanted }.collectLatest { next ->
                if (next == null || next.choice != choice) {
                    player?.close()
                    player = null
                    choice = null
                    sounding = null
                }
                if (next == null) return@collectLatest
                if (player == null) {
                    val made = make(next.choice) ?: return@collectLatest
                    player = made
                    choice = next.choice
                    sounding = next.choice
                }
                // The ear hears halves and doubles, not steps.
                player?.volume(next.level * next.level)
            }
        }
    }

    fun background() {
        visible = false
        stopTrying()
    }

    private fun look() {
        others = audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }
        silent = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
    }

    // ---- Playing ---------------------------------------------------------------------------------------------------

    private interface Player {
        fun volume(value: Float)
        fun close()
    }

    private var rendered: Pair<MenuTrack, ShortArray>? = null

    private suspend fun make(choice: String): Player? {
        val song = songs.firstOrNull { it.choice == choice }
        val track = MenuTrack.entries.firstOrNull { it.name == choice } ?: MenuTrack.Glass
        val loop = if (song != null) null else rendered?.takeIf { it.first == track }?.second
            ?: withContext(Dispatchers.Default) { Synth.render(track) }.also { rendered = track to it }
        return try {
            if (loop != null) LoopPlayer(loop) else SongPlayer(File(folder, song!!.file))
        } catch (error: Exception) {
            Log.w("kestrel-music", "can't play", error)
            null
        }
    }

    private class LoopPlayer(private val loop: ShortArray) : Player {
        private val track = AudioTrack.Builder().setAudioAttributes(ours)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(Synth.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(Synth.RATE / 2, AudioTrack.getMinBufferSize(Synth.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        @Volatile private var going = true

        init {
            track.setVolume(0f)
            track.play()
            thread(name = "menu-music") {
                var at = 0
                while (going) {
                    val wrote = track.write(loop, at, minOf(4096, loop.size - at))
                    if (wrote <= 0) break
                    at += wrote
                    if (at >= loop.size) at = 0
                }
                track.release()
            }
        }

        override fun volume(value: Float) { if (going) runCatching { track.setVolume(value) } }
        override fun close() {
            going = false
            // Wakes a write that waits for room; the thread lets go of the rest.
            runCatching { track.pause(); track.flush() }
        }
    }

    private class SongPlayer(file: File) : Player {
        private val player = MediaPlayer()

        init {
            try {
                player.setAudioAttributes(ours)
                player.setDataSource(file.path)
                player.isLooping = true
                player.setVolume(0f, 0f)
                player.prepare()
                player.start()
            } catch (error: Exception) {
                player.release()
                throw error
            }
        }

        override fun volume(value: Float) = player.setVolume(value, value)
        override fun close() = player.release()
    }

    // ---- The player's songs ----------------------------------------------------------------------------------------

    private val index get() = File(folder, "songs.json")

    private fun read(): List<Song> = runCatching {
        val all = JSONArray(index.readText())
        (0 until all.length()).map { all.getJSONObject(it) }.map { Song(it.getString("id"), it.getString("name"), it.getString("file")) }
            .filter { File(folder, it.file).exists() }
    }.getOrDefault(emptyList())

    private fun keep(next: List<Song>) {
        songs = next
        val text = JSONArray(next.map { JSONObject().put("id", it.id).put("name", it.name).put("file", it.file) }).toString()
        runCatching {
            val part = File(index.path + ".part")
            part.writeText(text)
            part.renameTo(index)
        }
    }

    /** Copies a song in and chooses it. */
    fun add(uri: Uri) {
        KestrelApp.scope.launch {
            if (songs.size >= LIMIT) { App.notice = "You can keep up to $LIMIT songs. Delete one first."; return@launch }
            val song = withContext(Dispatchers.IO) { runCatching { copy(uri) }.getOrNull() }
            if (song == null) { App.notice = "That song can't be played. Use MP3, M4A, AAC, WAV, OGG or FLAC, without copy protection."; return@launch }
            keep(songs + song)
            Prefs.musicTrack = song.choice
        }
    }

    private fun copy(uri: Uri): Song {
        val resolver = KestrelApp.context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            ?: uri.lastPathSegment.orEmpty().substringAfterLast('/')
        val kind = name.substringAfterLast('.', "").lowercase()
        require(kind in ENDINGS)
        val id = UUID.randomUUID().toString()
        val file = File(folder, "$id.$kind")
        try {
            resolver.openInputStream(uri)!!.use { from -> file.outputStream().use { from.copyTo(it) } }
            val player = MediaPlayer()
            try {
                player.setDataSource(file.path)
                player.prepare()
                check(player.duration > 500)
            } finally {
                player.release()
            }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        return Song(id, name.substringBeforeLast('.').take(60), file.name)
    }

    fun rename(song: Song, name: String) {
        val next = name.trim().take(60)
        if (next.isNotEmpty()) keep(songs.map { if (it.id == song.id) it.copy(name = next) else it })
    }

    fun delete(song: Song) {
        if (trying == song.id) stopTrying()
        if (Prefs.musicTrack == song.choice) Prefs.musicTrack = MenuTrack.Glass.name
        keep(songs.filter { it.id != song.id })
        File(folder, song.file).delete()
    }

    /** Twenty seconds of a song, with the menu's own music quiet meanwhile. Again stops it. */
    fun toggleTrying(song: Song) {
        val again = trying == song.id
        stopTrying()
        if (again) return
        trying = song.id
        ending = KestrelApp.scope.launch { delay(20_000); trying = null }
    }

    fun stopTrying() {
        ending?.cancel()
        trying = null
    }
}
