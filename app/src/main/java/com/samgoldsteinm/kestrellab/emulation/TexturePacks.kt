package com.samgoldsteinm.kestrellab.emulation

import android.system.Os
import android.util.Log
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File

/**
 * HD texture packs: one folder for each console, laid out as the iPhone's Texture Packs folder (and the catalog's
 * `extras.textures`), so a pack synced from another device lands where it is used, and a pack here is listed under the
 * same path there:
 *
 * | Folder           | Inside              | The emulator reads it at                         |
 * |------------------|---------------------|--------------------------------------------------|
 * | GameCube and Wii | `<disc ID>/…`       | Dolphin: `<saves>/User/Load/Textures`            |
 * | PSP              | `<game ID>/…`       | PPSSPP: `<saves>/PSP/TEXTURES`                   |
 * | 3DS              | `<title ID>/…`      | Azahar: `<saves>/Azahar/load/textures`           |
 * | Nintendo 64      | `<header name>/…`   | GLideN64: `<system>/Mupen64plus/hires_texture`   |
 *
 * The emulator's place is a link to the console's folder, made before a game starts, so a pack is kept once.
 * Kestrel Lab comes with no packs.
 */
object TexturePacks {
    private const val TAG = "kestrel-textures"

    val root: File get() = File(KestrelApp.context.filesDir, "Texture Packs")

    private val folders = linkedMapOf(
        "GameCube and Wii" to setOf(GameSystem.GameCube, GameSystem.Wii),
        "PSP" to setOf(GameSystem.Psp),
        "3DS" to setOf(GameSystem.N3ds),
        "Nintendo 64" to setOf(GameSystem.N64),
    )

    fun supports(system: GameSystem) = folders.values.any { system in it }

    fun folder(system: GameSystem): File? = folders.entries.firstOrNull { system in it.value }?.let { File(root, it.key) }

    /** What the console's emulator is told, with packs on or off for this game. */
    fun options(system: GameSystem, on: Boolean): Map<String, String> {
        val value = if (on) "enabled" else "disabled"
        return when (system) {
            GameSystem.GameCube, GameSystem.Wii -> mapOf("dolphin_load_custom_textures" to value)
            GameSystem.Psp -> mapOf("ppsspp_texture_replacement" to value)
            GameSystem.N3ds -> mapOf("citra_custom_textures" to value)
            // Full alpha is what packs made for GLideN64 expect.
            GameSystem.N64 -> mapOf("mupen64plus-txHiresEnable" to if (on) "True" else "False", "mupen64plus-txHiresFullAlphaChannel" to if (on) "True" else "False")
            else -> emptyMap()
        }
    }

    /** Before a game with packs on starts: its emulator's place for packs becomes a link to the console's folder. Off the main thread. */
    fun link(system: GameSystem, saves: File, systemFolder: File) {
        val shown = folder(system)?.apply { mkdirs() } ?: return
        val place = when (system) {
            GameSystem.GameCube, GameSystem.Wii -> File(saves, "User/Load/Textures")
            GameSystem.Psp -> File(saves, "PSP/TEXTURES")
            GameSystem.N3ds -> File(saves, "Azahar/load/textures")
            GameSystem.N64 -> File(systemFolder, "Mupen64plus/hires_texture")
            else -> return
        }
        try {
            place.parentFile?.mkdirs()
            val there = runCatching { Os.readlink(place.path) }.getOrNull()
            if (there == shown.path) return
            if (there != null) place.delete()
            // A real folder the player or the emulator made is left alone: nothing in it is ever moved or removed.
            else if (place.exists()) { if (place.isDirectory && place.list().isNullOrEmpty()) place.delete() else return }
            Os.symlink(shown.path, place.path)
        } catch (error: Exception) {
            Log.w(TAG, "no link for ${system.label}: ${error.javaClass.simpleName}")
        }
    }

    /** Every pack file here, by its path in the catalog ("GameCube and Wii/GALE01/…"). Off the main thread. */
    fun local(): Map<String, File> {
        val files = sortedMapOf<String, File>()
        for (name in folders.keys) {
            val console = File(root, name)
            for (pack in console.listFiles().orEmpty()) if (pack.isDirectory && !pack.name.startsWith(".")) walk(pack, "$name/${pack.name}", files, 0)
        }
        return files
    }

    private fun walk(directory: File, prefix: String, files: MutableMap<String, File>, depth: Int) {
        if (depth >= 8) return
        for (item in directory.listFiles().orEmpty()) {
            if (item.name.startsWith(".") || item.name.endsWith(".part")) continue
            val path = "$prefix/${item.name}"
            if (item.isDirectory) walk(item, path, files, depth + 1) else if (item.isFile && safe(path)) files[path] = item
        }
    }

    /** Where a pack file another device lists goes here: under a console folder and a pack folder, or null. */
    fun place(path: String): File? {
        if (!safe(path)) return null
        val parts = path.split('/')
        if (parts.size < 3 || parts[0] !in folders) return null
        return File(root, path)
    }

    private fun safe(path: String) = path.isNotEmpty() && !path.startsWith("/") && '\\' !in path && path.length < 1024 &&
        path.split('/').none { it.isEmpty() || it == "." || it == ".." }
}
