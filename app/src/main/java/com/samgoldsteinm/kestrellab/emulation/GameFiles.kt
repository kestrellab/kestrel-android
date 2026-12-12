package com.samgoldsteinm.kestrellab.emulation

import android.net.Uri
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.Discs
import com.samgoldsteinm.kestrellab.library.Game

/** Opens a disc game's files for the emulator, which asks for them by name from a thread of its own. */
object GameFiles {
    /** Names under this folder are the player's files; cores/files.c sends them here. */
    const val FOLDER = "/kestrel-game/"

    @Volatile private var game: Game? = null

    fun offer(next: Game?) { game = next }

    /** Called from host.cpp. A file descriptor the emulator closes itself, or -1. */
    @JvmStatic
    fun open(name: String): Int {
        val game = game ?: return -1
        val own = Uri.parse(game.uri)
        val uri = if (name.equals(game.fileName, ignoreCase = true)) own else Discs.beside(own, name) ?: return -1
        return runCatching { KestrelApp.context.contentResolver.openFileDescriptor(uri, "r")?.detachFd() }.getOrNull() ?: -1
    }
}
