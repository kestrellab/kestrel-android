package com.samgoldsteinm.kestrellab.library

import java.util.Locale

/**
 * Where the game files Kestrel Lab keeps itself go, decided without Android so it can be tested. Those files are the games
 * it receives from the iPhone (over Wi-Fi or from Google Drive), downloads under way, and the copies old iPhone games are
 * played from. They live in the app's own folder on a volume, `…/Android/data/<package>/files/`, under `Games/` and
 * `Drive/`; the same path below that folder on every volume.
 */
object Places {
    /** What the player chose: this device, or a volume by its folder's path. */
    sealed interface Chosen {
        data object Device : Chosen
        data class Volume(val path: String) : Chosen
        /** A card that was chosen and isn't there now. */
        data class Missing(val path: String) : Chosen
    }

    /** Kept space on the volume after anything is written there. */
    const val MARGIN = 200L shl 20

    /** `saved` is "" for this device. `mounted` are the app's folders on the other volumes that are there now. */
    fun chosen(saved: String, mounted: List<String>): Chosen = when {
        saved.isEmpty() -> Chosen.Device
        saved in mounted -> Chosen.Volume(saved)
        else -> Chosen.Missing(saved)
    }

    /** The part of a path below the app's own folder, on whichever volume ("Games/NES/Game.nes"), or null when it isn't in one. */
    fun relative(path: String, pkg: String): String? = path.substringAfter("/Android/data/$pkg/files/", "").ifEmpty { null }

    /** A file of the app's own on a volume that isn't there now: the one it is on isn't among those mounted. */
    fun onMissingVolume(path: String, pkg: String, mounted: List<String>): Boolean =
        relative(path, pkg) != null && mounted.none { path.startsWith("$it/") }

    fun enoughRoom(needed: Long, free: Long): Boolean = needed <= 0 || needed <= free - MARGIN

    /** What the move does with one file. */
    enum class Step {
        /** Copy it there, check it, and then do as Finish does. */
        Copy,
        /** It is there already, whole (a move stopped part of the way): point to it and delete the original. */
        Finish,
    }

    /**
     * Where one file goes and what is left to do. The name it has, or the first "Name (2).ending" that is free or already
     * holds this very file: so a move that was stopped finds its own copy, and another file of the same name is never replaced.
     */
    fun place(relative: String, exists: (String) -> Boolean, same: (String) -> Boolean): Pair<String, Step> {
        for (name in names(relative)) {
            if (!exists(name)) return name to Step.Copy
            if (same(name)) return name to Step.Finish
        }
        throw IllegalStateException("no free name for $relative")
    }

    /** The name, then "Name (2).ending", "Name (3).ending"… Only the last part of a path changes. */
    fun names(relative: String): Sequence<String> {
        val folder = relative.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val file = relative.substringAfterLast('/')
        val dot = file.lastIndexOf('.').takeIf { it > 0 }
        val base = if (dot == null) file else file.substring(0, dot)
        val ending = if (dot == null) "" else file.substring(dot)
        return sequenceOf(relative) + (2..999).asSequence().map { "$folder$base ($it)$ending" }
    }

    /** Whether a file in the app's folder is one the move takes: games and downloads, never one that is still being written. */
    fun moves(relative: String): Boolean {
        val parts = relative.split('/')
        return parts.size >= 2 && parts[0] in setOf(GAMES, DRIVE) && parts.none { it.isEmpty() || it.startsWith(".") || it.endsWith(".part") }
    }

    enum class Kind { Received, OldIphone, Downloading, Other }

    /**
     * What a file in the app's folder is. Received games are in a folder for their console (`Games/<console>/…`, Catalog's
     * Layout.received and Layout.kept), and the copies for old iPhone games straight in `Games/`.
     */
    fun kind(relative: String): Kind = when {
        relative.startsWith("$GAMES/") -> if (relative.count { it == '/' } == 1) Kind.OldIphone else Kind.Received
        relative.startsWith("$DRIVE/") -> Kind.Downloading
        else -> Kind.Other
    }

    /** A size as people read it, as Android's own settings count: 1000 to a kilobyte. */
    fun size(bytes: Long): String {
        if (bytes < 1000) return if (bytes == 1L) "1 byte" else "${bytes.coerceAtLeast(0)} bytes"
        var value = bytes.toDouble()
        var unit = 0
        val units = listOf("KB", "MB", "GB", "TB", "PB")
        value /= 1000
        while (value >= 999.5 && unit < units.lastIndex) { value /= 1000; unit++ }
        val shown = if (value < 9.95) String.format(Locale.US, "%.1f", value).removeSuffix(".0") else Math.round(value).toString()
        return "$shown ${units[unit]}"
    }

    const val GAMES = "Games"
    const val DRIVE = "Drive"
}
