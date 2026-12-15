package com.samgoldsteinm.kestrellab.emulation

import android.graphics.Bitmap
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File

/**
 * Save states, named as on the iPhone (docs/sync-format.md of the Windows app): States/<game>/manual-N.state with a
 * picture beside it, and auto-0 for where the game was left. A state only means something to the emulator that wrote it,
 * so a third file says which one that was, and Session never hands a state to another.
 */
class SaveState(val file: File) {
    val automatic = file.name.startsWith("auto")
    val number = file.name.substringAfter('-').substringBefore('.').toIntOrNull() ?: 0
    val time = file.lastModified()
    val picture = File(file.path.removeSuffix(".state") + ".png")
    val core: String? get() = File(file.path.removeSuffix(".state") + ".core").takeIf { it.exists() }?.readText()

    fun delete() {
        listOf(".state", ".png", ".core").forEach { File(file.path.removeSuffix(".state") + it).delete() }
    }
}

object SaveStates {
    fun folder(game: String) = File(KestrelApp.context.filesDir, "States/$game").apply { mkdirs() }

    /** Build 9 put the app's own commit in ClownMDEmu's version. It is the same emulator, so its states still load. */
    fun sameCore(one: String?, other: String?): Boolean {
        fun plain(name: String?) = if (name == "ClownMDEmu v1.6.12 e9b0764") "ClownMDEmu v1.6.12 004044c" else name
        return plain(one) == plain(other)
    }

    /** Newest first. */
    fun list(game: String): List<SaveState> = folder(game).listFiles { file -> file.name.endsWith(".state") }.orEmpty()
        .map(::SaveState).sortedByDescending { it.time }

    fun automatic(game: String) = File(folder(game), "auto-0.state").takeIf { it.exists() }?.let(::SaveState)

    /** Writes the running game's state. Call away from the main thread. */
    fun write(game: String, automatic: Boolean): Boolean {
        val name = if (automatic) "auto-0" else "manual-${(list(game).filter { !it.automatic }.maxOfOrNull { it.number } ?: -1) + 1}"
        val folder = folder(game)
        if (automatic) automatic(game)?.let { keepIfForeign(game, it) }
        if (!Native.save(File(folder, "$name.state").path)) return false
        File(folder, "$name.core").writeText(Native.coreName())
        runCatching {
            picture()?.let { bitmap -> File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        return true
    }

    /** An automatic state from another emulator version can't be loaded now, but might be again: it is kept, not replaced. */
    private fun keepIfForeign(game: String, old: SaveState) {
        if (old.core == null || SaveStates.sameCore(old.core, Native.coreName())) return
        val number = (list(game).filter { !it.automatic }.maxOfOrNull { it.number } ?: -1) + 1
        listOf(".state", ".png", ".core").forEach { ending ->
            File(folder(game), "auto-0$ending").renameTo(File(folder(game), "manual-$number$ending"))
        }
    }

    private val opening get() = File(KestrelApp.context.filesDir, "reports/opening-state.txt")

    /**
     * Around loading the state where a game was left. An emulator can close the whole app while it loads a state it can't
     * read (one made by an earlier build of it): the next start then sets that state aside, so Play starts the game.
     */
    fun opening(game: String?) {
        runCatching { if (game == null) opening.delete() else { opening.parentFile?.mkdirs(); opening.writeText(game) } }
    }

    /** At start: the game whose state closed the app, its state now set aside; null when there was none. */
    fun recover(): String? = runCatching {
        val game = opening.takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }
        opening.delete()
        game?.also { setAside(it) }
    }.getOrNull()

    /** The automatic state becomes an ordinary one: still there for the player, no longer where Play goes. */
    fun setAside(game: String) {
        if (automatic(game) == null) return
        val number = (list(game).filter { !it.automatic }.maxOfOrNull { it.number } ?: -1) + 1
        listOf(".state", ".png", ".core").forEach { File(folder(game), "auto-0$it").renameTo(File(folder(game), "manual-$number$it")) }
    }

    /** What the game shows now, at its own size, stretched to the shape it has on screen. */
    fun picture(): Bitmap? {
        val data = Native.picture() ?: return null
        val width = data[0]
        val height = data[1]
        val shape = data[2] / 10000f
        val bitmap = Bitmap.createBitmap(data, 3, width, width, height, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(bitmap, (height * 2 * shape).toInt().coerceAtLeast(1), height * 2, true)
    }
}
