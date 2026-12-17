package com.samgoldsteinm.kestrellab.sync

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.AddFiles
import com.samgoldsteinm.kestrellab.library.Archives
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.library.Storage
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Google Drive as a place to add games from, as the iPhone's GoogleDriveGames and the PC: the player picks a Google account,
 * browses My Drive or Shared with me, chooses folders and files, and the games found in them are downloaded here and go
 * through Add files like any other. It only reads, with Google's read-only access, asked for on Google's own page. Apart
 * from Cloud Sync's Google Drive, which sees only the files Kestrel Lab made.
 */
object DriveGames {
    const val MY_DRIVE = "root"
    const val SHARED = "shared"
    private const val FOLDER = "application/vnd.google-apps.folder"

    private val accountFile get() = File(KestrelApp.context.noBackupFilesDir, "drive-games-account.txt")
    var account by mutableStateOf(runCatching { accountFile.readText().trim().ifEmpty { null } }.getOrNull())
        private set
    /** Google's question, for the page to open. */
    var question by mutableStateOf<Intent?>(null)

    fun connect(account: String) {
        accountFile.writeText(account)
        this.account = account
    }

    fun disconnect() {
        accountFile.delete()
        account = null
        Google.forget()
    }

    class Item(val id: String, val name: String, val folder: Boolean, val size: Long) {
        val ending get() = name.substringAfterLast('.', "").lowercase()
    }

    /** A game a look found, with the files it needs beside it (a .cue's tracks). */
    class Found(val file: Item, val companions: List<Item>, val folder: String) {
        val size get() = file.size + companions.sumOf { it.size }
    }

    /** Whether Kestrel Lab plays a file with this name, or unpacks it; a .bin only through its .cue. */
    fun isGame(name: String): Boolean {
        val ending = name.substringAfterLast('.', "").lowercase()
        if (ending.isEmpty() || ending == "bin" || ending == "m3u" || '.' !in name) return false
        return AddFiles.consoles(name).isNotEmpty() || ending in Archives.endings
    }

    private fun encode(text: String) = URLEncoder.encode(text, "UTF-8")
    private fun JsonObject.text(name: String) = get(name)?.jsonPrimitive?.contentOrNull

    private fun account() = account ?: throw SyncProblem("Choose a Google account first.")

    /** What is in a folder, folders first. Never on the main thread. */
    suspend fun list(folder: String): List<Item> {
        val query = if (folder == SHARED) "sharedWithMe and trashed = false" else "'${folder.replace("'", "\\'")}' in parents and trashed = false"
        val items = mutableListOf<Item>()
        var next: String? = null
        do {
            val answer = Json.parseToJsonElement(Google.text(account(), "/drive/v3/files?pageSize=1000&supportsAllDrives=true&includeItemsFromAllDrives=true&q=" +
                encode(query) + "&fields=" + encode("nextPageToken,files(id,name,mimeType,size,shortcutDetails)") + (next?.let { "&pageToken=" + encode(it) } ?: ""),
                Google.READ_ALL)).jsonObject
            for (entry in answer["files"]?.jsonArray.orEmpty()) {
                val file = entry.jsonObject
                var id = file.text("id") ?: continue
                var type = file.text("mimeType").orEmpty()
                // A shortcut stands for what it points at.
                if (type == "application/vnd.google-apps.shortcut") (file["shortcutDetails"] as? JsonObject)?.let { target ->
                    id = target.text("targetId") ?: id
                    type = target.text("targetMimeType") ?: type
                }
                val isFolder = type == FOLDER
                if (!isFolder && type.startsWith("application/vnd.google-apps.")) continue
                items += Item(id, file.text("name").orEmpty(), isFolder, file.text("size")?.toLongOrNull() ?: 0)
            }
            next = answer.text("nextPageToken")
        } while (next != null)
        return items.sortedWith(compareBy<Item>({ !it.folder }, { it.name.lowercase() }))
    }

    /** The games in the chosen folders and files, through every folder inside them. */
    suspend fun scan(chosen: List<Item>, told: (String) -> Unit): List<Found> {
        val found = mutableListOf<Found>()
        val seen = HashSet<String>()
        val waiting = ArrayDeque(chosen.map { it to it.name })
        var folders = 0
        while (waiting.isNotEmpty()) {
            val (item, place) = waiting.removeFirst()
            if (!seen.add(item.id)) continue
            if (!item.folder) { if (isGame(item.name)) found += Found(item, emptyList(), place); continue }
            folders++
            told("Looking in ${item.name}… ($folders ${if (folders == 1) "folder" else "folders"}, ${found.size} ${if (found.size == 1) "game" else "games"} so far)")
            val inside = list(item.id)
            for (child in inside) {
                if (child.folder) { waiting += child to child.name; continue }
                if (child.ending == "cue") {
                    val stem = child.name.substringBeforeLast('.').lowercase()
                    val tracks = inside.filter { !it.folder && it.ending == "bin" && it.name.lowercase().startsWith(stem) }
                    if (seen.add(child.id)) found += Found(child, tracks, item.name)
                } else if (isGame(child.name) && seen.add(child.id)) found += Found(child, emptyList(), item.name)
            }
        }
        return found.sortedBy { it.file.name.lowercase() }
    }

    /** Where downloaded games are kept: with the games Kestrel Lab keeps itself, a folder each. */
    fun home(): File = File(Storage.gamesRoot() ?: throw SyncProblem(Storage.missingWords), "${Places.GAMES}/Google Drive")

    private fun safe(name: String) = name.map { if (it in "/\\:*?\"<>|" || it.isISOControl()) ' ' else it }.joinToString("").trim().trimStart('.').ifEmpty { "game" }

    /**
     * Downloads a game and its companions, carrying on from where an earlier download stopped; the main file back. `at`
     * hears the bytes so far.
     */
    suspend fun download(game: Found, at: (Long) -> Unit): File {
        val folder = File(home(), safe(game.file.name.substringBeforeLast('.')) + " [" + game.file.id.take(8) + "]").apply { mkdirs() }
        var before = 0L
        for (file in listOf(game.file) + game.companions) {
            val target = File(folder, safe(file.name))
            if (target.isFile && target.length() == file.size) { before += file.size; at(before); continue }
            val part = File(folder, ".${target.name}.part")
            Google.patiently {
                val from = if (part.isFile) part.length() else 0L
                Google.open(account(), "/drive/v3/files/${encode(file.id)}?alt=media&supportsAllDrives=true&acknowledgeAbuse=true", from, Google.READ_ALL) { input, partial ->
                    val start = if (partial) from else 0L
                    FileOutputStream(part, partial).use { out -> input.copyCounting(out) { at(before + start + it) } }
                }
                true
            }
            if (file.size > 0 && part.length() != file.size) { part.delete(); throw SyncProblem("Google Drive didn't send all of ${file.name}. Try again.") }
            if (!part.renameTo(target)) throw SyncProblem("${file.name} couldn't be kept. There may not be enough space.")
            before += file.size
        }
        return File(folder, safe(game.file.name))
    }
}
