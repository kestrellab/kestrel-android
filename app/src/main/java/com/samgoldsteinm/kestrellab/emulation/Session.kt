package com.samgoldsteinm.kestrellab.emulation

import android.graphics.Rect
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.SystemFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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
    private var touching = false
    /** Frames the game made in the last second, for the player who wants to see it. */
    var rate by mutableFloatStateOf(0f)
        private set
    private var watch: Job? = null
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
                    val data = try {
                        Library.read(game)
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
                    // The emulator tells a CreatiVision game from a ColecoVision one by this, whatever the player's file is called.
                    val ending = if (game.system == GameSystem.CreatiVision) "crv" else game.extension
                    val options = (game.system.options() + GameLanguage.options(game.system, GameSettings[game].language)).flatMap { listOf(it.key, it.value) }.toTypedArray()
                    Native.start("lib${game.system.core}_libretro.so", data, "${saves.path}/${game.id}.$ending", system.path,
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
                applySettings()
                if (foreground && !paused) go() else paused = true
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

    /** Does `work` on a game's saves while nothing is playing it; false when it is being played. */
    suspend fun withSaves(game: String, work: () -> Unit): Boolean = lock.withLock {
        if (App.playing?.id == game) return@withLock false
        withContext(Dispatchers.IO) { work() }
        savesChanged++
        true
    }

    fun pause() {
        if (paused || App.playing == null) return
        paused = true
        Pads.release()
        if (stage == Stage.Playing) halt()
        countTime()
    }

    private fun go() {
        Native.run(true)
        val game = App.playing ?: return
        if (Prefs.rumble && GameSettings[game].rumble) Rumble.start()
        watch?.cancel()
        watch = KestrelApp.scope.launch {
            var frames = Native.frames()
            var time = System.nanoTime()
            while (isActive) {
                delay(1000)
                val now = Native.frames()
                val at = System.nanoTime()
                rate = (now - frames) * 1e9f / (at - time)
                frames = now
                time = at
                when (Native.aheadNews()) {
                    1 -> App.notice = "Run-ahead set to 1 frame: 2 frames slowed the game down."
                    2 -> App.notice = "Run-ahead is off for now: it slowed the game down."
                    3, 4 -> App.notice = "Run-ahead is off: this game can't use it."
                }
            }
        }
    }

    private fun halt() {
        Native.run(false)
        Rumble.stop()
        watch?.cancel()
        rate = 0f
    }

    /** Puts Settings and the game's own choices into effect, also while it runs. The language needs a new start. */
    fun applySettings() {
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        val own = GameSettings[game]
        Native.latency(own.latency().milliseconds)
        Native.ahead(own.ahead(game.system).ordinal)
        Pads.use(game.system, Mappings.active(game), own.hold)
        applyArea()
    }

    fun resume() {
        if (!paused || stage != Stage.Playing) return
        paused = false
        since = System.currentTimeMillis()
        go()
    }

    /** Ends the game, keeping where it was. */
    fun leave() {
        val game = App.playing ?: return
        val running = stage == Stage.Playing
        if (running) halt()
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
            Share.sync()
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
    fun area(next: Rect, touch: Boolean) {
        if (next == area && touch == touching) return
        area = Rect(next)
        touching = touch
        applyArea()
    }

    fun applyArea() {
        val game = App.playing ?: return
        if (stage != Stage.Playing) return
        val own = GameSettings[game]
        val touch = if (touching) own.touchPicture(game.system) else TouchPicture.Fit
        val unlit = game.system in setOf(GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance)
        Native.viewport(area.left, area.top, area.right, area.bottom, own.smooth(), if (touch == TouchPicture.Stretch) -1f else own.shape.ratio,
            touch == TouchPicture.Fill, own.effect(game.system).ordinal, unlit, game.system == GameSystem.Ds)
    }
}
