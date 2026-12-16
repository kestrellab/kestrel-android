package com.samgoldsteinm.kestrellab.emulation

import java.io.File

/**
 * Dolphin's shader caches, lent to a GameCube or Wii match (Session.restartForMatch). The match boots in a Dolphin User
 * folder of its own, so that nothing of this device's (its config, game settings, Wii memory, cards or texture packs) can
 * reach the room. Without this its shaders would all be compiled again while it plays, and in a room any pause on one
 * device pauses everyone, mostly on loading screens and menus. Only the caches of what is drawn are copied: the compiled
 * pipelines (the `.cache` files in `User/Cache/Shaders`) and the list of pipelines the game has used (`User/Cache/<game ID>.uidcache`).
 * They never change what the game does, only how soon a picture can be drawn. What the match adds comes back after it.
 */
object MatchShaders {
    /** The cache files under a Dolphin User folder, by their place in it. */
    private fun caches(user: File): Map<String, File> {
        val shaders = File(user, "Cache/Shaders").listFiles { file -> file.isFile && file.name.endsWith(".cache") }.orEmpty()
        val uids = File(user, "Cache").listFiles { file -> file.isFile && file.name.endsWith(".uidcache") }.orEmpty()
        return (shaders.map { "Cache/Shaders/${it.name}" to it } + uids.map { "Cache/${it.name}" to it }).toMap()
    }

    /** Copies each of `from`'s caches that `to` lacks or has less of; whole, through a file renamed at the end. */
    private fun copy(from: File, to: File): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        for ((place, file) in caches(from)) {
            val there = File(to, place)
            if (there.isFile && there.length() >= file.length()) continue
            there.parentFile?.mkdirs()
            val part = File(there.path + ".part")
            runCatching {
                file.copyTo(part, overwrite = true)
                if (!part.renameTo(there)) { there.delete(); check(part.renameTo(there)) }
                count++
                bytes += file.length()
            }.onFailure { part.delete() }
        }
        return count to bytes
    }

    /** Before the match boots: the game's own caches into the match's User folder. */
    fun lend(game: File, match: File): String {
        val (count, bytes) = copy(File(game, "User"), File(match, "User"))
        return if (count == 0) "no shader cache to lend" else "the game's shader cache lent to the match: $count files, ${bytes / 1024} KB"
    }

    /** After the match (Dolphin stopped): what it compiled goes back to the game's own caches. */
    fun bringBack(match: File, game: File): String {
        val (count, bytes) = copy(File(match, "User"), File(game, "User"))
        return if (count == 0) "the match's shader cache had nothing new" else "the match's shader cache kept for the game: $count files, ${bytes / 1024} KB"
    }
}
