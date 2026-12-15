package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.OpenableColumns
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.PackPlan
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.StateImport
import com.samgoldsteinm.kestrellab.emulation.TexturePacks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Settings › Add files: any mix of files and zips, or a folder, each sorted by [FileSort] and handed to the part of the
 * app that already takes it. Games, system files and manuals go in at once (the library, System files, Manuals), so
 * that a save, a state or a texture pack picked with its game can go to that game; saves, states and packs are then
 * listed, each with the game it seems to be for, for the player to check before anything is put in place.
 */
object AddFiles {
    /** A save, state or texture pack waiting for the player: what it is, and the games it may be for, the likeliest first. */
    class Item(val name: String, val kind: FileSort.Kind, val what: String, val likely: List<Game>, val sure: Game?) {
        internal var save: SaveImport.Found? = null
        internal var uri: Uri? = null
        internal var pack: TexturePacks.Source? = null
    }

    /** `done`: what already went in. `items`: what waits for the player. `left`: what can't be used, with the reason. */
    class Review(val done: List<String>, val items: List<Item>, val left: List<Pair<String, String>>)

    private fun nameAndSize(uri: Uri): Pair<String, Long> = runCatching {
        KestrelApp.context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) (it.getString(0) ?: "") to (if (it.isNull(1)) 0L else it.getLong(1)) else null
        }
    }.getOrNull()?.takeIf { it.first.isNotEmpty() } ?: ((uri.lastPathSegment?.substringAfterLast('/') ?: "file") to 0L)

    private fun head(uri: Uri, count: Int): ByteArray = runCatching {
        KestrelApp.context.contentResolver.openInputStream(uri)!!.use { input ->
            val bytes = ByteArray(count)
            var got = 0
            while (got < count) { val n = input.read(bytes, got, count - got); if (n < 0) break; got += n }
            bytes.copyOf(got)
        }
    }.getOrDefault(ByteArray(0))

    /** Sorts what was picked, puts games, system files and manuals in place, and lists the rest. Off the main thread is done inside. */
    suspend fun scan(files: List<Uri>, folder: Uri?): Review {
        val done = mutableListOf<String>()
        val left = mutableListOf<Pair<String, String>>()
        val games = mutableListOf<Uri>()
        val system = mutableListOf<Uri>()
        val manuals = mutableListOf<Uri>()
        val saves = mutableListOf<Uri>()
        val states = mutableListOf<Pair<String, Uri>>()
        val packs = mutableListOf<Triple<String, TexturePacks.Source, List<String>>>()
        withContext(Dispatchers.IO) {
            for (uri in files) {
                val (name, size) = nameAndSize(uri)
                val zip = name.endsWith(".zip", true)
                val entries = if (zip) runCatching { TexturePacks.paths(TexturePacks.Zip(uri)) }.getOrNull() else null
                if (zip && entries == null) { left += name to "This zip can't be opened."; continue }
                val kind = FileSort.kind(name, size, if (zip) ByteArray(0) else head(uri, 0x1000), entries,
                    systemFile = SystemFiles.named(name) != null || VitaSystem.isUpdate(name), manual = Manuals.isManual(name))
                when (kind) {
                    FileSort.Kind.Game -> games += uri
                    FileSort.Kind.SystemFile -> system += uri
                    FileSort.Kind.Manual -> manuals += uri
                    FileSort.Kind.Save -> saves += uri
                    FileSort.Kind.State -> states += name to uri
                    FileSort.Kind.TexturePack -> packs += Triple(name, TexturePacks.Zip(uri), entries!!)
                }
            }
            if (folder != null) {
                val paths = runCatching { TexturePacks.paths(TexturePacks.Tree(folder)) }.getOrDefault(emptyList())
                val name = paths.firstOrNull()?.substringBefore('/') ?: "The folder"
                if (PackPlan.guess(paths) != null) packs += Triple(name, TexturePacks.Tree(folder), paths)
            }
        }
        // A folder that isn't a texture pack is a folder of games, kept in the library as Add a folder of games does.
        if (folder != null && packs.none { it.second is TexturePacks.Tree }) { Library.addFolder(folder); done += "The folder is added to your library: its games show as they are found." }
        if (system.isNotEmpty()) done += withContext(Dispatchers.IO) { SystemFiles.keep(system) }
        if (games.isNotEmpty()) {
            val before = Library.games.size
            Library.addNow(games)
            val added = Library.games.size - before
            done += when (added) { 0 -> "No new games in ${if (games.size == 1) "that file" else "those files"}."; 1 -> "Added 1 game."; else -> "Added $added games." }
        }
        if (manuals.isNotEmpty()) { Manuals.add(manuals); done += "${manuals.size} ${if (manuals.size == 1) "manual" else "manuals"} added to Manuals." }

        val items = mutableListOf<Item>()
        withContext(Dispatchers.IO) {
            if (saves.isNotEmpty()) {
                val scan = runCatching { SaveImport.scan(saves) }.getOrNull()
                if (scan == null) left += "Saves" to "Those files couldn't be read."
                scan?.found?.forEach { one -> items += Item(one.name, FileSort.Kind.Save, one.kind.what, one.likely, one.sure).also { it.save = one } }
                scan?.left?.let { left += it }
            }
            for ((name, uri) in states) {
                val scored = Library.games.filter { it.system.states }.map { it to SaveImport.score(name.substringBeforeLast(".state", name) + ".x", it) }.sortedByDescending { it.second }
                val best = scored.filter { it.second >= 0.95f }
                items += Item(name, FileSort.Kind.State, "Save state", scored.map { it.first }, best.singleOrNull()?.first).also { it.uri = uri }
            }
            if (packs.isNotEmpty()) {
                val ids = Library.games.filter { it.system in PackPlan.systems }.associateWith { TexturePacks.gameId(it) }
                for ((name, source, paths) in packs) {
                    val (console, id) = PackPlan.guess(paths) ?: (null to null)
                    val fits = Library.games.filter { game -> game.system in PackPlan.systems &&
                        (console == null || game.system == console || console == GameSystem.GameCube && game.system == GameSystem.Wii) }
                    val byId = if (id == null) emptyList() else fits.filter { game -> ids[game]?.let { it == id || it.take(3) == id } == true }
                    val scored = fits.map { it to SaveImport.score(name, it) }.sortedByDescending { it.second }
                    val sure = byId.singleOrNull() ?: if (byId.isEmpty()) scored.filter { it.second >= 0.95f }.singleOrNull()?.first else null
                    val count = paths.count { path -> console?.let { PackPlan.keeps(path, it) } ?: true }
                    val what = "Texture pack${id?.let { " for $it" } ?: ""}, ${"%,d".format(count)} ${if (count == 1) "file" else "files"}"
                    if (fits.isEmpty()) left += name to "There's no ${console?.label ?: "game"} game in your library for this texture pack. Add the game, then add the pack again."
                    else items += Item(name, FileSort.Kind.TexturePack, what, byId + scored.map { it.first }.filter { it !in byId }, sure).also { it.pack = source }
                }
            }
        }
        return Review(done, items, left)
    }

    /** Puts each item in place for the game chosen for it. Says what went in, and what didn't. */
    suspend fun commit(chosen: Map<Item, Game>, counted: (String) -> Unit = {}): String {
        val lines = mutableListOf<String>()
        val saves = chosen.filterKeys { it.save != null }.mapKeys { it.key.save!! }
        if (saves.isNotEmpty()) lines += try {
            val done = SaveImport.commit(saves)
            "Imported ${done.count} ${if (done.count == 1) "save" else "saves"}; the game reads it when it starts." + done.problems.joinToString("") { " $it" }
        } catch (problem: SaveProblem) { problem.message!! }
        for ((item, game) in chosen) {
            val uri = item.uri ?: continue
            var problem: String? = null
            val done = Session.withSaves(game.id) {
                problem = try {
                    KestrelApp.context.contentResolver.openInputStream(uri)!!.use { SaveStates.import(game.id, it) }
                    null
                } catch (e: StateImport.Problem) { e.message } catch (e: Exception) { "That file couldn't be read." }
            }
            lines += if (!done) "${item.name}: close ${game.title} first." else problem?.let { "${item.name}: $it" } ?: "The state is under ${game.title}'s saves."
        }
        for ((item, game) in chosen) {
            val source = item.pack ?: continue
            lines += try {
                val added = withContext(Dispatchers.IO) {
                    TexturePacks.install(game, source, TexturePacks.gameId(game)) { counted("${item.name}: ${"%,d".format(it)} files in") }
                }
                withContext(Dispatchers.Main) { if (!GameSettings[game].hdTextures) GameSettings.change(game) { copy(hdTextures = true) } }
                "Texture pack for ${game.title}: ${"%,d".format(added.files)} files, HD textures on."
            } catch (problem: PackPlan.Problem) { "${item.name}: ${problem.message}" }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { "${item.name} couldn't be copied. There may not be enough space." }
        }
        return lines.joinToString(" ")
    }

    fun discard() = SaveImport.discard()
}
