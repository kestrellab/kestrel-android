package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.Session
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One game's saves for the consoles whose emulators keep them in a folder of their own (PSP, Wii, Wii U, Vita), in a
 * zip laid out as that emulator lays them out, so PPSSPP, Dolphin, Cemu or Vita3K elsewhere can use them, and back.
 * Each such game has its own saves folder here (filesDir/Saves/<game id>), so no title code is needed.
 */
object ConsoleSaves {
    /** Inside the game's saves folder, and the name that part has in the zip. */
    private fun place(system: GameSystem): Pair<String, String>? = when (system) {
        GameSystem.Psp -> "PSP/SAVEDATA" to "PSP/SAVEDATA"
        GameSystem.Wii -> "User/Wii/title" to "Wii/title"
        GameSystem.WiiU -> "Cemu/save" to "usr/save/00050000"
        GameSystem.Vita -> "Vita3K/user/00/savedata" to "ux0/user/00/savedata"
        else -> null
    }

    fun suits(system: GameSystem) = place(system) != null

    private fun folder(game: Game) = File(KestrelApp.context.filesDir, "Saves/${game.id}/${place(game.system)!!.first}")

    fun has(game: Game) = suits(game.system) && folder(game).walkTopDown().any { it.isFile }

    private fun idle() { if (App.playing != null) throw SaveProblem("Close the game you're playing first.") }

    /** Writes the zip to `to`; the number of files. */
    suspend fun export(game: Game, to: Uri): Int {
        idle()
        val from = folder(game)
        val inZip = place(game.system)!!.second
        var count = 0
        Session.withSaves("") {
            KestrelApp.context.contentResolver.openOutputStream(to, "w")!!.use { out ->
                ZipOutputStream(out.buffered()).use { zip ->
                    from.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") }.sortedBy { it.path }.forEach { file ->
                        zip.putNextEntry(ZipEntry("$inZip/" + file.relativeTo(from).invariantSeparatorsPath).apply { time = file.lastModified() })
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        count++
                    }
                }
            }
        }
        if (count == 0) throw SaveProblem("This game has no saves yet.")
        return count
    }

    /**
     * Puts the zip's saves in place, replacing the same files; the game's current saves are backed up first. Takes the
     * layout export writes, or the same folders with anything in front of them (a whole memory stick or user folder).
     */
    suspend fun import(game: Game, from: Uri): Int {
        idle()
        val to = folder(game)
        val marker = place(game.system)!!.second
        val tail = marker.substringAfterLast('/')
        SaveBackup.before(game.title, listOf(game))
        var count = 0
        Session.withSaves("") {
            ZipInputStream(KestrelApp.context.contentResolver.openInputStream(from)!!.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    // Where the console's own save folder starts in this zip: the whole marker, or just its last part.
                    val at = name.indexOf("$marker/").takeIf { it >= 0 }?.let { it + marker.length + 1 }
                        ?: name.indexOf("$tail/").takeIf { it >= 0 }?.let { it + tail.length + 1 } ?: continue
                    val rest = name.substring(at)
                    if (rest.isEmpty() || rest.split('/').any { it == ".." || it.isEmpty() }) continue
                    val file = File(to, rest)
                    file.parentFile!!.mkdirs()
                    val part = File(file.path + ".part")
                    part.outputStream().use { zip.copyTo(it) }
                    if (!part.renameTo(file)) { file.delete(); part.renameTo(file) }
                    count++
                }
            }
        }
        if (count == 0) throw SaveProblem("No ${game.system.label} saves were found in that file.")
        return count
    }
}
