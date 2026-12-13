package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.EngineFiles
import com.samgoldsteinm.kestrellab.emulation.Native
import java.io.File

/**
 * The PlayStation Vita's firmware and its font package: update files (.PUP) that only the player can supply. The emulator
 * installs them into its own folder; Kestrel Lab never includes, finds or fetches either. Games play without them, but
 * some need the firmware's parts or the fonts.
 */
object VitaSystem {
    private fun fs() = EngineFiles.folder(GameSystem.Vita)?.let { File(it, "Vita3K/fs") }

    /** Off the main thread: the first look unpacks the emulator's own files. */
    fun firmware() = fs()?.let { File(it, "vs0/sys/external").isDirectory } == true
    fun fonts() = fs()?.let { File(it, "sa0/data/font/pvf").isDirectory } == true

    fun isUpdate(name: String) = name.endsWith(".pup", ignoreCase = true)

    /** Installs one of the player's update files. Off the main thread: it takes a while. Null when done, else why not. */
    fun install(uri: Uri): String? {
        val root = EngineFiles.folder(GameSystem.Vita) ?: return "The PlayStation Vita emulator isn't in this version."
        val copy = File(KestrelApp.context.cacheDir, "update.pup")
        try {
            KestrelApp.context.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it, 1 shl 20) } }
                ?: return "The file can't be opened."
            val head = copy.inputStream().use { stream -> ByteArray(5).also { stream.read(it) } }
            if (String(head, Charsets.ISO_8859_1) != "SCEUF") return "That isn't a PlayStation Vita update file."
            return if (Native.installVitaPup(copy.path, root.path) == 0) null else "The emulator couldn't install it. It may be damaged, or not for the PlayStation Vita."
        } catch (_: java.io.IOException) {
            return "There isn't enough free space to install it."
        } finally {
            copy.delete()
            SystemFiles.arrived()
        }
    }

    /** Takes away the installed firmware, or the fonts. Off the main thread. */
    fun remove(fonts: Boolean) {
        val fs = fs() ?: return
        (if (fonts) listOf("sa0") else listOf("os0", "vs0", "pd0")).forEach { File(fs, it).deleteRecursively() }
        SystemFiles.arrived()
    }
}
