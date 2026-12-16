package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.system.Os
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.AppLog
import java.io.File

/**
 * Neo Geo games that are MAME sets (mslug.zip), for Geolith, which opens only TerraOnion's .neo files: the set is turned
 * into one with lithogen (cores/build-lithogen.sh) the first time it starts, as the iPhone's NeoGeo does, and kept in the
 * app's cache under the set's name. The player's zip stays as it is, and still plays as an Arcade game if moved back.
 */
object NeoGeoSets {
    private val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("lithogen") }.onFailure { AppLog.write("game", "lithogen couldn't be loaded: ${it.message}") }.isSuccess
    }

    @JvmStatic private external fun convert(zip: String, out: String, aux: Array<String>): String?
    @JvmStatic private external fun parent(set: String): String?

    /** A MAME zip filed under Neo Geo, which has to be turned into a .neo before it can start. */
    fun needsConversion(game: Game) = game.system == GameSystem.NeoGeo && game.entry == null && game.extension == "zip"

    /** A Neo Geo set of MAME's (one that runs on the neogeo BIOS), by its name: it may be filed under Neo Geo too. */
    fun isNeoGeoSet(fileName: String) = ArcadeSets.sets[ArcadeSets.stem(fileName)]?.let { it.bios == "neogeo" || it.parent?.let { p -> ArcadeSets.sets[p]?.bios } == "neogeo" } == true

    class Problem(message: String) : Exception(message)

    /** The game's .neo, made the first time and whenever the zip changed since. Off the main thread; one at a time. */
    @Synchronized
    fun converted(game: Game): File {
        val set = ArcadeSets.stem(game.fileName)
        if (!loaded) throw Problem("Neo Geo games in MAME's zips can't be converted on this device.")
        val known = parent(set) ?: throw Problem("${game.fileName} isn't a Neo Geo set Kestrel Lab can convert. Neo Geo games are .neo files, " +
            "or MAME Neo Geo sets named the way MAME names them (mslug.zip).")
        val folder = File(KestrelApp.context.cacheDir, "NeoGeo/${game.id}").apply { mkdirs() }
        val output = File(folder, "$set.neo")
        val mark = File(folder, "made-from")
        val from = "${game.uri}|${game.size}"
        if (output.isFile && mark.isFile && mark.readText() == from) return output
        val held = mutableListOf<android.os.ParcelFileDescriptor>()
        try {
            fun path(uri: Uri): String? {
                if (uri.scheme == "file") return uri.path
                val pfd = KestrelApp.context.contentResolver.openFileDescriptor(uri, "r") ?: return null
                held += pfd
                return "/proc/self/fd/${pfd.fd}"
            }
            val zip = path(Uri.parse(game.uri)) ?: throw Problem("This game's file can't be opened. It may have been moved, or its folder is no longer shared with Kestrel Lab.")
            // A clone's parent beside it or in System files, and the arcade BIOS, which some sets read.
            val aux = mutableListOf<String>()
            if (known.isNotEmpty()) {
                (Discs.beside(Uri.parse(game.uri), "$known.zip")?.let { runCatching { path(it) }.getOrNull() }
                    ?: File(ArcadeSets.romsFolder, "$known.zip").takeIf { it.isFile }?.path
                    ?: Library.games.firstOrNull { it.id != game.id && ArcadeSets.stem(it.fileName) == known && it.extension == "zip" }?.let { path(Uri.parse(it.uri)) })
                    ?.let(aux::add)
            }
            listOf(File(SystemFiles.folder, "neogeo.zip"), File(ArcadeSets.biosFolder, "neogeo.zip")).firstOrNull { it.isFile }?.let { aux += it.path }
            val staged = File(folder, ".converting.neo")
            val wrong = convert(zip, staged.path, aux.toTypedArray())
            if (wrong != null) {
                staged.delete()
                throw Problem("${game.fileName} couldn't be turned into a Neo Geo cartridge: $wrong. A clone set also needs its parent set (add it like a game), " +
                    "and sets from a much older MAME may not match.")
            }
            output.delete()
            if (!staged.renameTo(output)) throw Problem("There isn't enough free space to open this game.")
            mark.writeText(from)
            AppLog.write("game", "Neo Geo: ${game.fileName} turned into $set.neo (${output.length() / 1024} KB)")
            return output
        } finally {
            held.forEach { runCatching { it.close() } }
        }
    }

    /** Links System files' neogeo.zip to the arcade's copy, so Geolith and MAME share one. Never over the player's own. */
    fun shareBios() {
        val own = File(SystemFiles.folder, "neogeo.zip")
        val arcade = File(ArcadeSets.biosFolder, "neogeo.zip")
        if (own.exists() || !arcade.isFile) return
        runCatching { Os.symlink(arcade.path, own.path) }
    }
}
