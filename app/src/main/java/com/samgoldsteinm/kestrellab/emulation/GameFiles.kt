package com.samgoldsteinm.kestrellab.emulation

import android.net.Uri
import android.os.ParcelFileDescriptor
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Discs
import com.samgoldsteinm.kestrellab.library.DiscSets
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File

/** Opens a disc game's files for the emulator, which asks for them by name from a thread of its own. */
object GameFiles {
    /** Names under this folder are the player's files; cores/files.c sends them here. */
    const val FOLDER = "/kestrel-game/"

    @Volatile private var game: Game? = null
    /** The list of a game's discs the emulator is given, made by the app: its name, and the file it is kept in. */
    @Volatile private var list: Pair<String, File>? = null

    fun offer(next: Game?) {
        game = next
        list = null
        swap = null
        told.clear()
    }

    /** The names the log has a line about, for this game: an emulator can open the same file hundreds of times. */
    private val told: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Opens one of the player's files to read, or null. The log says once for each file how that went. */
    private fun openOwn(uri: Uri, name: String): ParcelFileDescriptor? {
        val start = System.nanoTime()
        val result = runCatching { KestrelApp.context.contentResolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("nothing came back") }
        val problem = result.exceptionOrNull()
        if (told.add(if (problem == null) name else "$name, refused")) {
            val took = "${(System.nanoTime() - start) / 1_000_000} ms"
            AppLog.write("file", if (problem == null) "opened '$name', ${result.getOrNull()?.statSize} bytes, in $took"
                else "couldn't open '$name' after $took: ${problem.javaClass.simpleName}: ${problem.message}")
        }
        return result.getOrNull()
    }

    /** Whether the game's own file opens and gives its first bytes. Off the main thread. */
    fun readable(game: Game): Boolean {
        val file = openOwn(Uri.parse(game.uri), game.fileName) ?: return false
        return runCatching {
            ParcelFileDescriptor.AutoCloseInputStream(file).use { it.read(ByteArray(16)) > 0 }
        }.onFailure { AppLog.write("file", "couldn't read '${game.fileName}': ${it.javaClass.simpleName}: ${it.message}") }.getOrDefault(false)
    }

    /** A file of the app's own the emulator opens in place of the game's: a 3DS game's decrypted copy (N3dsDecryption). */
    @Volatile private var swap: Pair<String, File>? = null

    /** Offers `file` in place of the game's own; the name to open it by. After [offer]. */
    fun use(file: File): String {
        val game = game ?: return file.name
        // A name no file of the player's has, ending as the copy does (a .cia's copy is a .cxi).
        val name = "kestrel-decrypted-${game.id}.${file.extension}"
        swap = name to file
        return name
    }

    /**
     * For a game on several discs (DiscSets): a .m3u of them, kept in the app's cache, whose name is returned to be opened
     * as the game. Null for a game on one disc. Off the main thread, after [offer].
     */
    fun discList(game: Game): String? {
        val discs = DiscSets.discs(game)?.takeIf { it.size > 1 } ?: return null
        val own = Uri.parse(game.uri)
        // The PlayStation 2's emulator opens a disc's own file, not the .cue that names it.
        val names = discs.map { name ->
            if (game.system == GameSystem.Ps2 && name.endsWith(".cue", ignoreCase = true))
                Discs.beside(own, name)?.let(Discs::firstTrack)?.let { name.substringBeforeLast('/', "").let { folder -> if (folder.isEmpty()) it else "$folder/$it" } } ?: name
            else name
        }
        val file = File(KestrelApp.context.cacheDir, "Discs/${game.id}.m3u")
        if (runCatching { file.parentFile?.mkdirs(); file.writeText(names.joinToString("\n", postfix = "\n")) }.isFailure) return null
        // A name no file of the player's has, so it can't hide one.
        val name = "kestrel-discs-${game.id}.m3u"
        list = name to file
        return name
    }

    /** Called from host.cpp. A file descriptor the emulator closes itself, or -1. */
    @JvmStatic
    fun open(name: String): Int {
        val game = game ?: return -1
        swap?.let { (own, file) ->
            if (name.equals(own, ignoreCase = true)) return runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd() }.getOrDefault(-1)
        }
        list?.let { (own, file) ->
            if (name.equals(own, ignoreCase = true)) return runCatching { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd() }.getOrDefault(-1)
        }
        val own = Uri.parse(game.uri)
        val uri = if (name.equals(game.fileName, ignoreCase = true)) own else Discs.beside(own, name) ?: return -1
        return runCatching { openOwn(uri, name)?.detachFd() }.getOrNull() ?: -1
    }
}
