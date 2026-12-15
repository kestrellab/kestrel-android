package com.samgoldsteinm.kestrellab.emulation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.library.Storage
import java.io.File
import org.libsdl.app.SDLActivity

/**
 * Old iPhone games (iPhone OS 2 to 4) in touchHLE, as iDared 32bit v1.6.0 ships it: not a libretro core but its own
 * SDL program, so it runs in its own activity, in its own process, and that process ends with the game.
 *
 * touchHLE keeps its own files under SDL's external storage path: `Saves/<bundle id>/` (each game's own data),
 * `Options.txt` and `Log.txt`. SDL takes that path from Context.getExternalFilesDir(null) (SDLActivity's
 * getExternalStoragePath), which is always this device's volume, so that folder stays where it is: the hidden
 * `Android/data/<package>/files`, not Kestrel Lab's visible folder (Storage). Only touchHLE writes there.
 *
 * The game itself is only an argument (patch touchhle-0003), an absolute path that touchHLE opens as any file, so it can
 * be anywhere this app can read with a plain path. A game received from the iPhone is read where it is kept; any other is
 * copied once to `Games/` in Kestrel Lab's folder on the volume chosen in Settings, Storage (this device or an SD card), and
 * a copy made before is used from whichever volume it is on.
 */
object OldIphone {
    val folder: File get() = KestrelApp.context.getExternalFilesDir(null) ?: KestrelApp.context.filesDir

    /** Where touchHLE reads the game, copied there first if need be. Off the main thread. Storage.CardMissing when the card chosen for copies isn't there. */
    fun prepare(game: Game): File {
        if (game.isCopy) File(android.net.Uri.parse(game.uri).path.orEmpty()).takeIf { it.isFile }?.let { return it }
        val name = game.fileName.map { if (it in "/\\:*?\"<>|") '-' else it }.joinToString("")
        Storage.everywhere("${Places.GAMES}/$name").firstOrNull { it.isFile && it.length() == game.size }?.let { return it }
        val games = File(Storage.gamesRootOrThrow(), Places.GAMES).apply { mkdirs() }
        val target = File(games, name)
        if (game.size > games.usableSpace - (200L shl 20)) throw java.io.IOException("no space")
        val part = File(target.path + ".part")
        Library.stream(game).use { input -> part.outputStream().use { input.copyTo(it, 1 shl 18) } }
        check(part.renameTo(target))
        return target
    }

    /** touchHLE's log of the last game it ran (Log.txt beside its other files), or null when there is none. */
    fun lastLog(): File? = File(folder, "Log.txt").takeIf { it.isFile && it.length() > 0 }

    /** Shares the end of that log as text: the last 400 lines, where what went wrong is. */
    fun shareLog(context: Context) {
        val log = lastLog() ?: return
        val lines = runCatching { log.readLines() }.getOrDefault(emptyList())
        val text = "Kestrel Lab ${com.samgoldsteinm.kestrellab.BuildConfig.VERSION_NAME}, touchHLE's log" +
            (if (lines.size > 400) " (its last 400 of ${lines.size} lines)" else "") + ":\n\n" + lines.takeLast(400).joinToString("\n")
        runCatching {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun start(context: Context, file: File) {
        AppLog.write("touchHLE", "starting '${file.name}' in its own process")
        context.startActivity(Intent(context, OldIphoneActivity::class.java).putExtra(OldIphoneActivity.GAME, file.path)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** touchHLE's window. The game and its options are its arguments, as on the command line (patch touchhle-0003). */
class OldIphoneActivity : SDLActivity() {
    override fun getLibraries() = arrayOf("SDL2", "touchHLE")

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        AppLog.write("touchHLE", "SDL window opening, with SDL2 and touchHLE")
        super.onCreate(savedInstanceState)
    }

    override fun getArguments(): Array<String> {
        val game = intent?.getStringExtra(GAME) ?: return emptyArray()
        return arrayOf(game)
    }

    // SDL 2.26's HIDDeviceManager registers a receiver without saying whether others may send to it, which throws on
    // Android 14 and newer. USB broadcasts come from the system, so it is exported (as iDared's own activity does).
    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter): Intent? =
        if (Build.VERSION.SDK_INT >= 33) super.registerReceiver(receiver, filter, RECEIVER_EXPORTED) else super.registerReceiver(receiver, filter)

    override fun onDestroy() {
        super.onDestroy()
        AppLog.write("touchHLE", if (isFinishing) "the game ended" else "SDL window closed")
        // touchHLE can't start a second game in the same process: its process ends with the game.
        if (isFinishing) Runtime.getRuntime().exit(0)
    }

    companion object { const val GAME = "game" }
}
