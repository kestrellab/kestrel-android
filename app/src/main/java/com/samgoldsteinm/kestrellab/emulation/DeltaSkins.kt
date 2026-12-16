package com.samgoldsteinm.kestrellab.emulation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

/**
 * The skins the player imported (`.deltaskin` files, and `.manicskin` ones made the same way), and which one each console
 * and game uses, as the iPhone's SkinStore keeps them. Skins belong to their makers: none comes with the app, and the app
 * never downloads one. The player opens or shares a file into it, or picks one in Settings › Controls › Controller skins.
 */
object DeltaSkins {
    /** The consoles a skin can be made for (DeltaSkin.systems). */
    val consoles = listOf(GameSystem.GameBoyAdvance, GameSystem.GameBoyColor, GameSystem.GameBoy, GameSystem.Nes, GameSystem.Snes, GameSystem.N64,
        GameSystem.Ds, GameSystem.Ps1, GameSystem.Genesis)

    /** A game's own choice of Kestrel's buttons instead of a skin. */
    const val OWN = "own"

    private val folder get() = File(KestrelApp.context.filesDir, "skins").apply { mkdirs() }
    private val store by lazy { KestrelApp.context.getSharedPreferences("skins", Context.MODE_PRIVATE) }

    var all by mutableStateOf<List<DeltaSkin>>(emptyList())
        private set
    /** Goes up when a game's choice changes, so what shows it looks again. */
    private var revision by mutableIntStateOf(0)
    private var loaded = false

    /** Reads the skins folder, once; the app's start does it off the main thread. */
    suspend fun load(again: Boolean = false) {
        if (loaded && !again) return
        val found = withContext(Dispatchers.IO) {
            folder.listFiles { file -> file.isDirectory }.orEmpty().mapNotNull { runCatching { DeltaSkin.load(it) }.getOrNull() }
                .sortedBy { it.name.lowercase() }
        }
        withContext(Dispatchers.Main) { all = found; loaded = true }
    }

    fun of(system: GameSystem) = all.filter { system in it.systems }

    // ---- Which skin is used --------------------------------------------------------------------------------------------

    /** The skin chosen for a console, or null for Kestrel's own buttons. */
    fun chosen(system: GameSystem): DeltaSkin? = Prefs.consoleChoice("deltaSkin", system)?.let { id -> all.firstOrNull { it.id == id && system in it.systems } }

    /** Uses `skin` for every game of the console (null: Kestrel's own); a skin chosen means the console skin, not Full view. */
    fun choose(system: GameSystem, skin: DeltaSkin?) {
        Prefs.setConsoleChoice("deltaSkin", system, skin?.id)
        if (skin != null) com.samgoldsteinm.kestrellab.ui.TouchControls.setFullView(system, false)
    }

    /** A game's own choice: null to follow its console, [OWN] for Kestrel's buttons, or a skin's id. */
    fun gameChoice(game: Game): String? {
        revision
        return store.getString("game.${game.id}", null)
    }

    fun setGameChoice(game: Game, value: String?) {
        store.edit().apply { if (value == null) remove("game.${game.id}") else putString("game.${game.id}", value) }.apply()
        revision++
    }

    /**
     * The skin this game is played with, if any: the game's own choice wins; otherwise the console's, unless the player
     * chose Full view for the console.
     */
    fun active(game: Game, fullView: Boolean): DeltaSkin? {
        val own = gameChoice(game)
        if (own == OWN) return null
        own?.let { id -> all.firstOrNull { it.id == id && game.system in it.systems }?.let { return it } }
        return if (fullView) null else chosen(game.system)
    }

    // ---- Bringing one in -----------------------------------------------------------------------------------------------

    /** What an import came to: the skin, or a sentence for the player saying why not. */
    class Imported(val skin: DeltaSkin?, val message: String)

    private const val MOST = 200L shl 20

    /** A skin opened or shared into the app: imported and used for its consoles, as on the iPhone. True if the intent was a skin's. */
    fun received(intent: Intent?): Boolean {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> shared(intent)
            else -> null
        } ?: return false
        KestrelApp.scope.launch {
            val done = import(uri)
            done.skin?.let { skin ->
                skin.systems.forEach { choose(it, skin) }
                if (App.playing == null) App.open(com.samgoldsteinm.kestrellab.Page.Skins(skin.systems.first().id))
            }
            App.notice = if (done.skin != null) "${done.message} It's now used for ${done.skin.systems.joinToString(" and ") { it.label }} games." else done.message
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun shared(intent: Intent): Uri? = intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? Uri

    private fun nameOf(uri: Uri): String = runCatching {
        if (uri.scheme == "file") uri.lastPathSegment
        else KestrelApp.context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    /** Copies the file in, checks it, and unpacks it into the skins folder. Nothing is kept if it isn't a skin we can read. */
    suspend fun import(uri: Uri): Imported {
        val name = nameOf(uri)
        val done = withContext(Dispatchers.IO) {
            val temp = File(KestrelApp.context.cacheDir, "skin-${UUID.randomUUID()}")
            try {
                val copied = runCatching {
                    KestrelApp.context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
                }.getOrNull()
                if (copied == null) return@withContext Imported(null, "Kestrel Lab couldn't open that file.")
                if (copied > MOST) return@withContext Imported(null, "That file is too large to be a skin.")
                unpack(temp, name)
            } finally {
                temp.delete()
            }
        }
        if (done.skin != null) load(again = true)
        return done
    }

    /** The checks and unpacking, apart from where the file came from (the self-test calls it with its own files). */
    fun unpack(file: File, name: String): Imported {
        val manic = name.endsWith(".manicskin", ignoreCase = true)
        val target = File(folder, UUID.randomUUID().toString())
        fun fail(message: String): Imported { target.deleteRecursively(); return Imported(null, message) }
        val unpacked = runCatching { unzip(file, target) }.getOrDefault(false)
        if (!unpacked) return fail(if (manic) "That .manicskin isn't a zip like a Delta skin, so it isn't supported." else
            "That file isn't a skin Kestrel Lab can read: a .deltaskin is a zip, and this isn't one.")
        // Some skins are zipped with their folder around them: the one folder inside is lifted up.
        if (!File(target, "info.json").isFile) {
            target.listFiles()?.firstOrNull { File(it, "info.json").isFile }?.let { inner ->
                inner.listFiles()?.forEach { it.renameTo(File(target, it.name)) }
                inner.deleteRecursively()
            }
        }
        if (!File(target, "info.json").isFile) return fail(if (manic) "That .manicskin has no info.json like a Delta skin's, so it isn't supported." else
            "That file isn't a skin Kestrel Lab can read: there's no info.json inside.")
        val skin = runCatching { DeltaSkin.load(target) }.getOrNull()
            ?: return fail(if (manic) "That .manicskin's info.json isn't one Kestrel Lab can read, so it isn't supported." else
                "That file isn't a skin Kestrel Lab can read: its info.json has no layout Kestrel Lab understands.")
        if (skin.systems.isEmpty()) return fail("${skin.name} is for a system Kestrel Lab doesn't have skins for yet.")
        return Imported(skin, "Imported ${skin.name}.")
    }

    /** A zip's files into `target`, none outside it; false if it isn't a zip or is too large unpacked. */
    private fun unzip(file: File, target: File): Boolean {
        val root = target.canonicalFile.apply { mkdirs() }
        var total = 0L
        ZipFile(file).use { zip ->
            val entries = zip.entries().toList()
            if (entries.isEmpty() || entries.size > 4000) return false
            for (entry in entries) {
                if (entry.isDirectory || entry.name.startsWith("__MACOSX/")) continue
                val out = File(root, entry.name).canonicalFile
                if (!out.path.startsWith(root.path + File.separator)) continue
                out.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    out.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > MOST) return false
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
        }
        return true
    }

    /** Deletes an imported skin, and every choice of it. */
    suspend fun remove(skin: DeltaSkin) {
        for (system in skin.systems) if (Prefs.consoleChoice("deltaSkin", system) == skin.id) Prefs.setConsoleChoice("deltaSkin", system, null)
        val games = store.all.filter { it.value == skin.id }.keys
        store.edit().apply { games.forEach { remove(it) } }.apply()
        revision++
        withContext(Dispatchers.IO) {
            skin.folder.deleteRecursively()
            File(KestrelApp.context.cacheDir, "skin-images/${skin.id}").deleteRecursively()
        }
        load(again = true)
    }
}

/** Where an imported skin puts pieces of the game's picture (the DS's two screens), for the host (Native.pieces). */
object SkinScreens {
    private var pieces: FloatArray? = null

    /** Called as the player's screen is laid out; the host is told when it changes. */
    fun set(next: FloatArray?) {
        if (next contentEquals pieces) return
        pieces = next
        Session.applyArea()
    }

    /** Part of Session.applyArea, after the DS's own layout options. */
    fun apply(system: GameSystem) {
        val now = pieces?.takeIf { system == GameSystem.Ds }
        if (now != null) Native.option("melonds_screen_layout", "Top/Bottom")
        Native.pieces(now)
    }
}
