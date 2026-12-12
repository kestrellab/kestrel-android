package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.sync.Share
import java.io.ByteArrayOutputStream
import java.io.File

/** A file from a console itself, which only the player can supply. Kestrel Lab never includes, finds or fetches one. */
class SystemFile(val name: String, val system: GameSystem, val needed: Boolean, val about: String, vararg val alsoCalled: String)

object SystemFiles {
    private const val MOST = 32 shl 20

    val all = listOf(
        SystemFile("sl31253.bin", GameSystem.ChannelF, true, "The console's first chip"),
        SystemFile("sl31254.bin", GameSystem.ChannelF, true, "The console's second chip"),
        SystemFile("o2rom.bin", GameSystem.Odyssey2, true, "The console's startup program"),
        SystemFile("exec.bin", GameSystem.Intellivision, true, "The Executive"),
        SystemFile("grom.bin", GameSystem.Intellivision, true, "The graphics chip"),
        SystemFile("bioscv.rom", GameSystem.CreatiVision, true, "The console's startup program"),
        SystemFile("colecovision.rom", GameSystem.ColecoVision, true, "The console's startup program", "coleco.rom"),
        SystemFile("5200.rom", GameSystem.Atari5200, false, "A few games need it"),
        SystemFile("upd7801g.s01", GameSystem.SuperCassetteVision, true, "The console's startup program"),
        SystemFile("bios.sms", GameSystem.MasterSystem, false, "Shows the console's startup screen"),
        SystemFile("7800 BIOS (U).rom", GameSystem.Atari7800, false, "Shows the console's startup screen"),
        SystemFile("lynxboot.img", GameSystem.Lynx, false, "A few games need it"),
        SystemFile("bios.gg", GameSystem.GameGear, false, "Shows the console's startup screen"),
        SystemFile("aes.zip", GameSystem.NeoGeo, false, "The home console. Either this or neogeo.zip is needed"),
        SystemFile("neogeo.zip", GameSystem.NeoGeo, false, "The arcade machine. Either this or aes.zip is needed"),
        SystemFile("bios.min", GameSystem.PokemonMini, false, "Shows the startup screen"),
        SystemFile("bios7.bin", GameSystem.Ds, false, "All three together, for the few games that need them"),
        SystemFile("bios9.bin", GameSystem.Ds, false, "All three together, for the few games that need them"),
        SystemFile("firmware.bin", GameSystem.Ds, false, "All three together, for the few games that need them"),
    )

    val folder get() = File(KestrelApp.context.filesDir, "System").apply { mkdirs() }

    /** Goes up when a file is added or removed, so the settings page looks again. */
    var changed by mutableIntStateOf(0)
        private set

    fun has(name: String) = File(folder, name).exists()
    fun named(name: String) = all.firstOrNull { file -> file.name.equals(name, true) || file.alsoCalled.any { it.equals(name, true) } }

    /** Null when this console can play, else what it is waiting for, in words for the player. */
    fun missing(system: GameSystem): String? {
        val names = if (system == GameSystem.NeoGeo) {
            if (has("aes.zip") || has("neogeo.zip")) return null
            "aes.zip or neogeo.zip"
        } else {
            all.filter { it.system == system && it.needed && !has(it.name) }.ifEmpty { return null }.joinToString(" and ") { it.name }
        }
        return "${system.label} games need a file from the console itself: $names. If you have yours, add it in Settings, under System files."
    }

    /** Keeps a copy of one of the player's files. Off the main thread. False when it isn't a file any console uses. */
    fun keep(uri: Uri, name: String): Boolean {
        val file = named(name) ?: return false
        val data = KestrelApp.context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val block = ByteArray(65536)
            while (out.size() <= MOST) {
                val count = stream.read(block)
                if (count < 0) break
                out.write(block, 0, count)
            }
            out.toByteArray().takeIf { it.isNotEmpty() && it.size <= MOST }
        } ?: return false
        val part = File(folder, file.name + ".part")
        part.writeBytes(data)
        return part.renameTo(File(folder, file.name)).also { changed++; Share.systemFileAdded(file.name) }
    }

    /** Adds what it can of the files the player picked, and says what happened. */
    fun keep(uris: List<Uri>): String {
        val resolver = KestrelApp.context.contentResolver
        val added = uris.mapNotNull { uri ->
            val name = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: return@mapNotNull null
            name.takeIf { runCatching { keep(uri, name) }.getOrDefault(false) }
        }
        return when {
            added.isEmpty() -> "None of those is a file a console here uses. The name has to match the one in the list."
            added.size == uris.size -> "Added ${added.joinToString(", ")}."
            else -> "Added ${added.joinToString(", ")}. The others aren't files a console here uses."
        }
    }

    /** One of the player's files has come from their other device. */
    fun arrived() { changed++ }

    fun remove(file: SystemFile) {
        File(folder, file.name).delete()
        Share.systemFileRemoved(file.name)
        changed++
    }
}
