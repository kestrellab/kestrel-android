package com.samgoldsteinm.kestrellab.emulation

import android.graphics.Bitmap
import com.samgoldsteinm.kestrellab.KestrelApp
import java.io.File
import java.io.InputStream

/**
 * Save states, named as on the iPhone (docs/sync-format.md of the Windows app): States/<game>/manual-N.state with a
 * picture beside it, and auto-0 for where the game was left. A state only means something to the emulator that wrote it,
 * so a third file says which one that was, and Session never hands a state to another.
 */
class SaveState(val file: File) {
    val automatic = file.name.startsWith("auto")
    val number = file.name.substringAfter('-').substringBefore('.').toIntOrNull() ?: 0
    /** One of the saves made every so often while playing (auto-1, auto-2…), for the rewind timeline; auto-0 is where the game was left. */
    val series = automatic && number > 0
    val time = file.lastModified()
    val picture = File(file.path.removeSuffix(".state") + ".png")
    val core: String? get() = File(file.path.removeSuffix(".state") + ".core").takeIf { it.exists() }?.readText()
    /** Brought in from a file (SaveStates.import): an empty marker beside it says so. */
    val imported = File(file.path.removeSuffix(".state") + ".imported").exists()
    /** Its name in the lists. */
    val label: String get() = if (series) "Auto save" else if (automatic) "Where you left off" else if (imported) "Imported ${number + 1}" else "Save ${number + 1}"

    fun delete() {
        listOf(".state", ".png", ".core", ".imported").forEach { File(file.path.removeSuffix(".state") + it).delete() }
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
        if (automatic) automatic(game)?.let { keepIfForeign(game, it) }
        return write(game, if (automatic) "auto-0" else "manual-${next(game)}")
    }

    /** How many of the saves made every so often are kept for each game, as on the iPhone; the oldest go first. */
    const val SERIES_KEPT = 40

    /** The auto-save interval's choices, in seconds; 0 is off. */
    val INTERVALS = listOf(0, 10, 30, 60, 120)

    fun intervalLabel(seconds: Int) = when {
        seconds <= 0 -> "Off"
        seconds < 60 -> "$seconds s"
        else -> "${seconds / 60} min"
    }

    /** The next of the saves made every so often, then the oldest past the limit removed. Call away from the main thread. */
    fun writeSeries(game: String): Boolean {
        val numbers = list(game).filter { it.series }.map { it.number }
        if (!write(game, "auto-${(numbers.maxOrNull() ?: 0) + 1}")) return false
        val dropped = beyond(numbers, SERIES_KEPT - 1).toSet()
        list(game).filter { it.series && it.number in dropped }.forEach { it.delete() }
        return true
    }

    /** Of the saves numbered so, those past the newest `kept` (the highest numbers are the newest). */
    fun beyond(numbers: List<Int>, kept: Int): List<Int> = numbers.sortedDescending().drop(kept.coerceAtLeast(0))

    private fun write(game: String, name: String): Boolean {
        val folder = folder(game)
        if (!Native.save(File(folder, "$name.state").path)) return false
        File(folder, "$name.core").writeText(Native.coreName())
        runCatching {
            picture()?.let { bitmap -> File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
        return true
    }

    /** The number the next ordinary state takes. */
    private fun next(game: String) = (list(game).filter { !it.automatic }.maxOfOrNull { it.number } ?: -1) + 1

    /**
     * A state from a file becomes an ordinary one: a plain libretro state as it is, RetroArch's unwrapped (StateImport). It
     * gets no .core file, since which emulator version wrote it isn't known, so loading simply tries it. Call away from
     * the main thread, while the game isn't being played. Throws StateImport.Problem with words for the player.
     */
    fun import(game: String, input: InputStream) {
        val folder = folder(game)
        val received = File(folder, "import.tmp")
        val unpacked = File(folder, "import-unpacked.tmp")
        try {
            StateImport.receive(input, received)
            val name = "manual-${next(game)}"
            val state = File(folder, "$name.state")
            StateImport.unwrap(received, state, unpacked)
            File(folder, "$name.imported").writeText("")
        } finally {
            received.delete()
            unpacked.delete()
        }
    }

    /** A copy of a state to hand to another app, named for its game; only the last one is kept. */
    fun shareCopy(state: SaveState, title: String): File {
        val folder = File(KestrelApp.context.filesDir, "share/states")
        folder.deleteRecursively()
        folder.mkdirs()
        val name = "$title - ${state.label}".replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(100).ifEmpty { "Save state" }
        return state.file.copyTo(File(folder, "$name.state"), overwrite = true)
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
