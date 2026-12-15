package com.samgoldsteinm.kestrellab.library

import android.net.Uri
import android.provider.DocumentsContract
import com.samgoldsteinm.kestrellab.KestrelApp

/**
 * Games on more than one disc. A .m3u lists the discs; without one, files named "(Disc 1)", "(Disc 2)" and so on in the
 * same folder are a set too. The library shows a set as one game (its first disc, or the .m3u), and the game starts with
 * every disc in its emulator's list, so the pause menu's Switch disc can change them.
 */
object DiscSets {
    /** The consoles whose emulators change discs from a list (the libretro disk control interface). */
    val systems = setOf(GameSystem.Ps1, GameSystem.Saturn, GameSystem.Dreamcast, GameSystem.Ps2, GameSystem.GameCube, GameSystem.Wii)

    /** "(Disc 2)", "[Disc 2 of 3]", "(CD2)", "(Disk 2)". */
    private val MARK = Regex("""\s*[(\[]\s*(?:disc|disk|cd)\s*0*(\d{1,2})(?:\s*(?:of|/)\s*\d{1,2})?\s*[)\]]""", RegexOption.IGNORE_CASE)
    /** "Game Disc2", "Game_disc_2": at the very end of the name, as GameCube dumps often are. */
    private val TRAIL = Regex("""[\s_.-]+(?:disc|disk)[\s_]*0*(\d{1,2})$""", RegexOption.IGNORE_CASE)

    /** A disc's place in its set, and what the set's files have in common (the name without the number, lower case). */
    data class Numbered(val key: String, val number: Int)

    fun numbered(fileName: String): Numbered? {
        val stem = fileName.substringBeforeLast('.')
        val ending = fileName.substringAfterLast('.', "").lowercase()
        val marks = MARK.findAll(stem).toList()
        val mark = marks.singleOrNull() ?: TRAIL.find(stem)?.takeIf { marks.isEmpty() } ?: return null
        val number = mark.groupValues[1].toIntOrNull() ?: return null
        val rest = stem.removeRange(mark.range).replace(Regex("""\s+"""), " ").trim().lowercase()
        return if (rest.isEmpty()) null else Numbered("$rest.$ending", number)
    }

    /** The files a .m3u lists, in its order: no comments or blank lines, with forward slashes. */
    fun playlist(text: String): List<String> = text.removePrefix("﻿").lineSequence().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.replace('\\', '/').removePrefix("./") }.toList()

    /** The items in the order of their numbers, when they are 1, 2, 3… with none missing or twice; else null. */
    fun <T> ordered(items: List<Pair<T, Int>>): List<T>? {
        if (items.size < 2) return null
        val sorted = items.sortedBy { it.second }
        return if (sorted.withIndex().all { (index, item) -> item.second == index + 1 }) sorted.map { it.first } else null
    }

    /**
     * The library with each set shown once: the discs a .m3u beside them lists, and the later discs of a numbered set whose
     * first disc is there, are left out. `folderOf` says which folder a game's file is in; `listed` reads a .m3u game's list.
     */
    fun group(games: List<Game>, folderOf: (Game) -> String, listed: (Game) -> List<String>?): List<Game> {
        val hidden = mutableSetOf<String>()
        // A .m3u's discs, in its own folder (or a folder under it).
        val lists = games.filter { it.entry == null && it.extension == "m3u" }
        for (list in lists) {
            val names = listed(list)?.map { it.lowercase() } ?: continue
            val folder = folderOf(list)
            for (game in games) {
                if (game === list || game.entry != null || game.system != list.system) continue
                val own = folderOf(game)
                val path = if (own == folder) game.fileName else if (own.startsWith("$folder/")) own.removePrefix("$folder/") + "/" + game.fileName else continue
                if (path.lowercase() in names) hidden += game.id
            }
        }
        // Numbered sets of the consoles that can change discs.
        games.filter { it.system in systems && it.entry == null && it.id !in hidden && it.extension != "m3u" }
            .mapNotNull { game -> numbered(game.fileName)?.let { game to it } }
            .groupBy { (game, number) -> Triple(game.system, folderOf(game), number.key) }.values
            .forEach { set -> ordered(set.map { it.first to it.second.number })?.drop(1)?.forEach { hidden += it.id } }
        return if (hidden.isEmpty()) games else games.filter { it.id !in hidden }
    }

    // ---- On the device ---------------------------------------------------------------------------------------------

    /** A game's folder, from the path Android gives its document. */
    fun folderOf(game: Game): String {
        val uri = Uri.parse(game.uri)
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return uri.path.orEmpty().substringBeforeLast('/')
        return id.substring(0, maxOf(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1).trimEnd('/')
    }

    /** A .m3u game's list; null when it can't be read. Off the main thread. */
    fun listed(game: Game): List<String>? = runCatching {
        KestrelApp.context.contentResolver.openInputStream(Uri.parse(game.uri))?.use { playlist(String(it.readNBytes(65536), Charsets.UTF_8)) }
    }.getOrNull()

    /**
     * The discs a game starts with, in order, as names beside its file: a .m3u's list, or the numbered set the game is the
     * first disc of. Null for a game on one disc. Off the main thread.
     */
    fun discs(game: Game): List<String>? {
        if (game.system !in systems || game.entry != null) return null
        if (game.extension == "m3u") return listed(game)?.takeIf { it.isNotEmpty() }
        val own = numbered(game.fileName)?.takeIf { it.number == 1 } ?: return null
        val names = siblings(Uri.parse(game.uri)) ?: return null
        return ordered(names.mapNotNull { name -> numbered(name)?.takeIf { it.key == own.key }?.let { name to it.number } })
    }

    /** The names of the files in the folder this file is in; null without permission for the folder. */
    private fun siblings(uri: Uri): List<String>? = runCatching {
        if (!DocumentsContract.isTreeUri(uri)) return null
        val id = DocumentsContract.getDocumentId(uri)
        val cut = maxOf(id.lastIndexOf('/'), id.lastIndexOf(':'))
        if (cut < 0) return null
        val parent = id.substring(0, cut).let { if (id[cut] == ':') "$it:" else it }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parent)
        KestrelApp.context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { rows ->
            buildList { while (rows.moveToNext()) rows.getString(0)?.let(::add) }
        }
    }.getOrNull()
}
