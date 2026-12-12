package com.samgoldsteinm.kestrellab.emulation

import android.graphics.Rect
import android.net.Uri
import android.provider.DocumentsContract
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Discs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The game being played. Everything here runs on the main thread; the slow parts go elsewhere, one at a time. */
object Session {
    enum class Stage { Loading, Playing, Failed }

    var stage by mutableStateOf(Stage.Loading)
        private set
    var problem by mutableStateOf("")
        private set
    var paused by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    /** Goes up when a state is written or removed, so lists of them look again. */
    var savesChanged by mutableStateOf(0)
        private set

    private val lock = Mutex()
    private var surface: Surface? = null
    private var area = Rect()
    private var since = 0L
    private var foreground = true

    /** Straight into the game: where it was left, or the given state, or from the start. */
    fun play(game: Game, from: SaveState? = null, fresh: Boolean = false) {
        if (App.playing != null) return
        App.playing = game
        stage = Stage.Loading
        paused = false
        speed = 1f
        KestrelApp.scope.launch {
            lock.withLock {
                var note: String? = null
                val wrong = withContext(Dispatchers.IO) {
                    SystemFiles.missing(game.system)?.let { return@withContext it }
                    val disc = game.system in Discs.systems
                    GameFiles.offer(if (disc) game else null)
                    if (disc && game.extension == "cue" && !DocumentsContract.isTreeUri(Uri.parse(game.uri)))
                        return@withContext "This disc is made of several files. Add the folder it is in, instead of the file, so all of them can be opened."
                    val data = try {
                        if (disc) ByteArray(0) else Library.read(game)
                    } catch (_: Exception) {
                        return@withContext "This game's file can't be opened. It may have been moved, or its folder is no longer shared with Kestrel Lab."
                    } catch (_: OutOfMemoryError) {
                        return@withContext "This game is too big to open."
                    }
                    val context = KestrelApp.context
                    val system = SystemFiles.folder
                    val saves = File(context.filesDir, "Saves").apply { mkdirs() }
                    val own = if (game.system.ownFolder) File(saves, game.id).apply { mkdirs() } else saves
                    // For the few emulators that only open files: a copy that lasts as long as the game is being played.
                    val content = File(context.cacheDir, "Playing").apply { deleteRecursively(); mkdirs() }
                    val options = (game.system.options() + listOfNotNull(game.system.controller?.let { "kestrel_device" to it.toString() }))
                        .flatMap { listOf(it.key, it.value) }.toTypedArray()
                    Pads.stick = game.system.hasStick
                    Native.start("lib${game.system.core}_libretro.so", data,
                        if (disc) GameFiles.FOLDER + game.fileName else "${saves.path}/${game.id}.${game.extension}", system.path,
                        own.path, "${saves.path}/${game.id}.sav", content.path, options)?.let { return@withContext it }
                    val state = from ?: if (fresh || !Prefs.resumeGames) null else SaveStates.automatic(game.id)
                    if (state != null) note = open(state)
                    null
                }
                if (App.playing?.id != game.id) return@withLock // left while it was loading; `leave` is waiting to stop it
                if (wrong != null) {
                    problem = wrong
                    stage = Stage.Failed
                    return@withLock
                }
                note?.let { App.notice = it }
                Library.markPlayed(game.id)
                since = System.currentTimeMillis()
                stage = Stage.Playing
                Native.volume(Prefs.volume)
                surface?.let(Native::surface)
                applyArea()
                if (foreground && !paused) Native.run(true) else paused = true
            }
        }
    }

    /** Null when the state was loaded, else why not. */
    private fun open(state: SaveState): String? {
        val core = state.core
        if (core != null && !SaveStates.sameCore(core, Native.coreName())) {
            return "That save state was made by another version of this console's emulator, so it can't be opened. Your in-game saves are fine."
        }
        return if (Native.load(state.file.path)) null else "That save state couldn't be opened. Your in-game saves are fine."
    }

    fun pause() {
        if (paused || App.playing == null) return
        paused = true
        Pads.release()
        if (stage == Stage.Playing) Native.run(false)
        countTime()
    }

    fun resume() {
        if (!paused || stage != Stage.Playing) return
        paused = false
        since = System.currentTimeMillis()
        Native.run(true)
    }

    /** Ends the game, keeping where it was. */
    fun leave() {
        val game = App.playing ?: return
        val running = stage == Stage.Playing
        if (running) Native.run(false)
        countTime()
        App.playing = null
        Pads.release()
        KestrelApp.scope.launch {
            lock.withLock {
                withContext(Dispatchers.IO) {
                    if (running) SaveStates.write(game.id, automatic = true)
                    Native.stop()
                }
                savesChanged++
            }
        }
    }

    /** The app went out of sight: Android may end it at any time, so the game is saved now. */
    fun background() {
        foreground = false
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        pause()
        KestrelApp.scope.launch { lock.withLock { withContext(Dispatchers.IO) { SaveStates.write(game.id, automatic = true) } } }
    }

    fun foreground() { foreground = true }

    private fun countTime() {
        val game = App.playing ?: return
        if (since == 0L) return
        Library.addPlayTime(game.id, (System.currentTimeMillis() - since) / 1000)
        since = 0
    }

    fun changeSpeed(value: Float) {
        speed = value
        Native.speed(value)
    }

    fun changeVolume(value: Float) {
        Prefs.volume = value
        Native.volume(value)
    }

    fun restart() {
        Native.reset()
        resume()
    }

    fun save() {
        val game = App.playing ?: return
        KestrelApp.scope.launch {
            val ok = lock.withLock { withContext(Dispatchers.IO) { SaveStates.write(game.id, automatic = false) } }
            savesChanged++
            App.notice = if (ok) "Saved." else "This game couldn't be saved here. Try again in a moment."
        }
    }

    fun load(state: SaveState) {
        KestrelApp.scope.launch {
            val note = lock.withLock { withContext(Dispatchers.IO) { open(state) } }
            if (note == null) resume() else App.notice = note
        }
    }

    fun delete(state: SaveState) {
        state.delete()
        savesChanged++
    }

    // ---- The picture's place on screen ----------------------------------------------------------------------------

    fun surface(next: Surface?) {
        surface = next
        if (stage == Stage.Playing) Native.surface(next)
    }

    /** Where the picture may be, in pixels. */
    fun area(next: Rect) {
        if (next == area) return
        area = Rect(next)
        applyArea()
    }

    fun applyArea() {
        if (stage == Stage.Playing) Native.viewport(area.left, area.top, area.right, area.bottom, Prefs.smoothPicture)
    }
}
