package com.samgoldsteinm.kestrellab.library

import com.samgoldsteinm.kestrellab.emulation.PackPlan
import com.samgoldsteinm.kestrellab.emulation.StateImport

/**
 * What a file the player picked in Settings › Add files is, so that each goes to the part of the app that takes it:
 * games to the library, a console's system files to System files, manuals to Manuals, in-game saves to Import saves,
 * save states to their game, texture packs to Texture Packs. Which game each is for is worked out after.
 *
 * Plain Kotlin, no Android: the unit tests run it as it is. Whether a file is a system file or a manual is said by the
 * caller (SystemFiles and Manuals know their names).
 */
object FileSort {
    enum class Kind { Game, SystemFile, Manual, Save, State, TexturePack }

    private val stateEnding = Regex("state\\d*|st\\d|ss\\d")
    /** Where consoles that keep saves in folders keep them, as zips of them hold them. */
    private val saveFolder = Regex("(^|/)(savedata|sce_sys|title/0001000[0-5]|title/0004000[02]|usr/save|save/0005)(/|$)", RegexOption.IGNORE_CASE)

    /** `entries`: a zip's or folder's files, when it is one. `head`: the file's first bytes. */
    fun kind(name: String, size: Long, head: ByteArray, entries: List<String>?, systemFile: Boolean, manual: Boolean): Kind {
        if (systemFile) return Kind.SystemFile
        if (entries != null) {
            if (PackPlan.guess(entries) != null) return Kind.TexturePack
            val files = entries.mapNotNull(PackPlan::clean).filter { path -> path.split('/').none { it.startsWith(".") || it == "__MACOSX" } }
            if (files.isNotEmpty() && files.all { saveFolder.containsMatchIn(it) || StateImport.looksLikeSave(it.substringAfterLast('/'), ByteArray(0), 0) && !it.endsWith(".zip", true) })
                return Kind.Save
            return Kind.Game
        }
        if (manual) return Kind.Manual
        val lower = name.lowercase()
        if (StateImport.isRetroArch(head) || stateEnding.matches(lower.substringAfterLast('.', "")) || lower.endsWith(".state.auto")) return Kind.State
        if (StateImport.looksLikeSave(name, head, size)) return Kind.Save
        return Kind.Game
    }
}
