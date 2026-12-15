package com.samgoldsteinm.kestrellab.library

import java.util.Locale

/**
 * Where the game files Kestrel Lab keeps itself go, decided without Android so it can be tested. Those files are the games
 * it receives from the iPhone (over Wi-Fi or from Google Drive), downloads under way, and the copies old iPhone games are
 * played from. They live in the app's own folder on a volume, `…/Android/media/<package>/`, under `Games/` and `Drive/`;
 * the same path below that folder on every volume. (Before, that folder was `…/Android/data/<package>/files/`, which
 * Android hides from file managers; FolderMove brings what is there across.)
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

    /**
     * The part of a path below the app's own folder, on whichever volume ("Games/NES/Game.nes"), or null when it isn't in
     * one. That folder is `Android/media/<package>` now, which the player can see, and was `Android/data/<package>/files`.
     */
    fun relative(path: String, pkg: String): String? =
        (path.substringAfter("/Android/media/$pkg/", "").ifEmpty { null } ?: path.substringAfter("/Android/data/$pkg/files/", "")).ifEmpty { null }

    /** A volume chosen before the app's folder moved (`…/Android/data/<package>/files`), as its folder now (`…/Android/media/<package>`). */
    fun visible(saved: String, pkg: String): String =
        if (saved.endsWith("/Android/data/$pkg/files")) saved.removeSuffix("/Android/data/$pkg/files") + "/Android/media/$pkg" else saved

    /**
     * The Files app's name for a folder of shared storage ("primary:Android/media/<package>" on this device,
     * "1A2B-3C4D:Android/media/<package>" on a card), or null when the path isn't on one.
     */
    fun documentId(path: String): String? {
        val emulated = Regex("""^/storage/emulated/0(/.*)?$""").find(path)
        if (emulated != null) return "primary:" + emulated.groupValues[1].removePrefix("/")
        val card = Regex("""^/storage/([0-9A-Za-z-]+)(/.*)?$""").find(path) ?: return null
        if (card.groupValues[1] in setOf("emulated", "self")) return null
        return card.groupValues[1] + ":" + card.groupValues[2].removePrefix("/")
    }

    /** The way to the app's folder on a volume, as a file manager shows it: "SD card › Android › media › <package>". */
    fun shown(volume: String, pkg: String) = "$volume › Android › media › $pkg"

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

    /**
     * Which game a file belongs to, for choosing games to move: the files of one game travel together. Received files are
     * named "<title> [<hash>].<ending>" (Catalog.game), so a disc's sheet and its tracks share their folder and title; any
     * other file is a game of its own.
     */
    fun group(relative: String): String {
        val folder = relative.substringBeforeLast('/', "")
        val file = relative.substringAfterLast('/')
        val title = Regex("""^(.*) \[[0-9a-fA-F]{6,}]""").find(file)?.groupValues?.get(1)
        return if (title == null || kind(relative) != Kind.Received) relative else "$folder/$title"
    }

    /** The name a group is shown by when no game in the library names it. */
    fun groupTitle(group: String): String {
        val name = group.substringAfterLast('/')
        // A grouped title has no ending left; a single file loses its ending and any " [hash]".
        return if (group != name && kind(group) == Kind.Received && Regex("""\.[A-Za-z0-9]{1,12}$""").find(name) == null) name
        else name.substringBeforeLast('.').replace(Regex(""" \[[0-9a-fA-F]{6,}]$"""), "").ifEmpty { name }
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
    /** In Games: what was unpacked from the archives the player added, a folder for each. */
    const val UNPACKED = "Unpacked"
}
