package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import java.util.zip.ZipInputStream

/**
 * What an emulator reads while it runs, from its own source: PPSSPP's fonts and lists, Dolphin's
 * settings for each game. It comes in the app and is unpacked
 * the first time it is needed, apart from the player's own system files so neither is ever taken for the other.
 */
object EngineFiles {
    /** The folder this console's emulator looks in, or null when that is the player's system files. Off the main thread. */
    fun folder(system: GameSystem): File? {
        val (name, place) = when (system) {
            GameSystem.Psp -> "PPSSPP" to "PPSSPP"
            GameSystem.GameCube, GameSystem.Wii -> "Dolphin" to "dolphin-emu"
            // All it needs is built in: an empty place for the settings and shaders it writes, away from the player's files.
            // Its shaders and icons; beside them the firmware, fonts and games the player installs, which an update keeps.
            GameSystem.Vita -> "Vita3K" to "Vita3K"
            // Its game profiles and fonts; beside them the keys, system files and saves, which an update keeps.
            GameSystem.WiiU -> "Cemu" to "Cemu"
            // Its machines, C-BIOS and databases; the player's own MSX2+ ROMs are put beside them before each game.
            GameSystem.Msx -> "MSX" to "bluemsx"
            GameSystem.Ps2 -> return File(KestrelApp.context.filesDir, "Engines").apply { mkdirs() }
            // Needs no file of the player's. Its caches and the link to its texture packs (TexturePacks.link) need a private
            // folder: the player's system files are in a shared one, which can't hold a link.
            GameSystem.N64 -> return File(KestrelApp.context.filesDir, "Engines/N64").apply { mkdirs() }
            // Eden and Eglantine keep their NAND, shaders and log here, each in a folder of its own name; their keys and
            // firmware folders are links to the player's in System files (SwitchFiles.prepare).
            GameSystem.Switch, GameSystem.Switch2 -> return File(KestrelApp.context.filesDir, "Engines/Switch").apply { mkdirs() }
            else -> return null
        }
        val root = File(KestrelApp.context.filesDir, "Engines")
        val ready = File(root, "$name.version")
        val version = BuildConfig.VERSION_CODE.toString()
        if (ready.isFile && ready.readText() == version) return root
        ready.delete()
        val inside = File(root, place).apply {
            when (system) {
                GameSystem.Vita -> listOf("shaders-builtin", "icons").forEach { File(this, it).deleteRecursively() }
                GameSystem.WiiU -> listOf("gameProfiles", "resources").forEach { File(this, it).deleteRecursively() }
                else -> deleteRecursively()
            }
            mkdirs()
        }
        ZipInputStream(KestrelApp.context.assets.open("engines/$name.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                File(inside, entry.name).apply { parentFile?.mkdirs() }.outputStream().use(zip::copyTo)
            }
        }
        ready.writeText(version)
        return root
    }
}
