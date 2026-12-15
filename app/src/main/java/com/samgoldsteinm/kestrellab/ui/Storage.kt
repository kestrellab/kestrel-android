package com.samgoldsteinm.kestrellab.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.library.Places
import com.samgoldsteinm.kestrellab.library.Storage
import android.content.Context
import android.content.Intent
import android.provider.DocumentsContract
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What Kestrel Lab keeps, where the games it downloads go, and moving those already here. */
@Composable
fun StorageScreen() {
    var counted by remember { mutableIntStateOf(0) }
    val moving = Storage.moving
    // Counted again when a move ends, and when asked.
    val key = counted to (moving == null)
    val volumes by produceState<List<Storage.Volume>?>(null, key, Storage.saved) { value = withContext(Dispatchers.IO) { runCatching { Storage.volumes() }.getOrNull() } }
    val usage by produceState<Storage.Usage?>(null, key, Storage.saved) { value = null; value = withContext(Dispatchers.IO) { runCatching { Storage.usage() }.getOrNull() } }
    val missing = volumes.let { list -> list != null && Storage.saved.isNotEmpty() && list.none { it.path == Storage.saved } }
    val there = if (Storage.saved.isEmpty()) "this device" else "the ${Storage.cardName}"
    // Choosing which games to move: the list, and what is ticked (by each game's group of files).
    var choosing by remember { mutableStateOf(false) }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    val movable by produceState<List<Storage.Movable>?>(null, key, Storage.saved, choosing) {
        value = if (!choosing) null else withContext(Dispatchers.IO) { runCatching { Storage.movable() }.getOrNull() }
    }

    SettingsPage("Storage") {
        KestrelFolder(volumes)

        Card("Where games Kestrel Lab downloads go", "Games from Google Drive and from your iPhone, and the copies old iPhone games are played from. " +
            "Android deletes Kestrel Lab's folder on an SD card when Kestrel Lab is uninstalled, as it does on this device.") {
            val list = volumes
            if (list == null) Txt("Looking…", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
            else {
                list.forEach { volume ->
                    ChoiceRow(volume.name, "${Places.size(volume.free)} free of ${Places.size(volume.total)}", volume.path == Storage.saved) {
                        if (moving == null) Storage.choose(volume)
                    }
                }
                if (missing) ChoiceRow(Storage.cardName, "Not in this device now", true) {}
                if (list.size == 1 && !missing) Txt("Android offers Kestrel Lab no SD card or other storage on this device.", 13f, weight = 500,
                    colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 8.dp))
            }
            if (missing) Txt("The ${Storage.cardName} isn't in this device, so nothing can be downloaded to it. Put it back, or choose This device.",
                13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp))
        }

        Card("Move them there", "One game at a time: each is copied, checked, and only then deleted from where it was. Its saves, save states and play time stay with it.") {
            val use = usage
            when {
                moving != null -> {
                    Txt(moving, 14f, weight = 600, modifier = Modifier.padding(top = 10.dp), lines = 2)
                    LinearProgressIndicator({ Storage.moved }, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = colours.v, trackColor = Color.White.copy(alpha = 0.15f))
                    LinkRow("Stop", "What is moved stays moved; the rest stays where it is") { Storage.stop() }
                }
                missing -> Txt("Choose a place that is here first.", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
                use == null -> Txt("Adding it up…", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
                use.elsewhere == 0L -> Txt("Everything is on $there already.", 14f, weight = 600, colour = Wafer.copy(alpha = 0.75f), modifier = Modifier.padding(vertical = 10.dp))
                else -> {
                    LinkRow("Move them all to $there", "${use.elsewhereFiles} ${if (use.elsewhereFiles == 1) "file" else "files"}, ${Places.size(use.elsewhere)}, " +
                        "are somewhere else") { Storage.move() }
                    LinkRow(if (choosing) "Close the list" else "Choose which games", if (choosing) "" else "Tick the ones to move to $there") {
                        choosing = !choosing
                        ticked = emptySet()
                    }
                }
            }
            if (choosing && moving == null && !missing) {
                val list = movable
                when {
                    list == null -> Txt("Looking…", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
                    list.isEmpty() -> Txt("Everything is on $there already.", 14f, weight = 600, colour = Wafer.copy(alpha = 0.75f), modifier = Modifier.padding(vertical = 10.dp))
                    else -> {
                        val all = list.map { it.group }.toSet()
                        val chosen = list.filter { it.group in ticked }
                        LinkRow(if (ticked.containsAll(all)) "Tick none" else "Tick all", "${list.size} ${if (list.size == 1) "game" else "games"}") {
                            ticked = if (ticked.containsAll(all)) emptySet() else all
                        }
                        list.forEach { game ->
                            SwitchRow(game.title, Places.size(game.bytes) + if (game.files > 1) " · ${game.files} files" else "", game.group in ticked) { on ->
                                ticked = if (on) ticked + game.group else ticked - game.group
                            }
                        }
                        if (chosen.isNotEmpty()) LinkRow("Move the ${chosen.size} chosen to $there", Places.size(chosen.sumOf { it.bytes })) {
                            Storage.move(chosen.map { it.group }.toSet())
                            choosing = false
                            ticked = emptySet()
                        }
                    }
                }
            }
            Storage.report?.let { Txt(it, 13f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 8.dp)) }
        }

        Card("What Kestrel Lab keeps", "Games in folders you added stay where they are and aren't counted.") {
            val use = usage
            LinkRow(if (use == null) "Adding it up…" else "All of it: ${Places.size(use.total)}", "Count again") { counted++ }
            use?.rows?.filter { it.bytes > 0 || it.title.startsWith("Games") }?.forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(row.title, 15f, weight = 600)
                        if (row.detail.isNotEmpty()) Txt(row.detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                    }
                    Txt(Places.size(row.bytes), 14f, weight = 700, colour = Wafer.copy(alpha = 0.85f), lines = 1)
                }
            }
        }
    }
}

/**
 * Kestrel Lab's folder on each volume, which the player can see and change by hand: where it is, a way to open it in the
 * Files app, and what each folder in it holds. Also what is being brought into it from where an older version kept things.
 */
@Composable
private fun KestrelFolder(volumes: List<Storage.Volume>?) {
    val context = LocalContext.current
    var opened by remember { mutableStateOf<String?>(null) }
    Card("Kestrel Lab's folder", "You can look in it and change it with the Files app, another file manager, or a computer connected by USB " +
        "(choose File transfer on the phone, then open Internal storage or the SD card, then Android, media). " +
        "Android deletes it when Kestrel Lab is uninstalled, as it does Kestrel Lab's other data: copy out what you want to keep first.") {
        Storage.bringing?.let { now ->
            Txt("Moving Kestrel Lab's files into this folder: $now", 14f, weight = 600, modifier = Modifier.padding(top = 10.dp), lines = 2)
            LinearProgressIndicator({ Storage.brought }, Modifier.fillMaxWidth().padding(vertical = 8.dp), color = colours.v, trackColor = Color.White.copy(alpha = 0.15f))
            Txt("Games can start once it's done. Until then, everything is used where it was.", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
        }
        Storage.stuck?.let { why ->
            if (Storage.bringing == null) {
                Txt(why, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 8.dp))
                LinkRow("Try again", "After making room") { Storage.begin() }
            }
        }
        val list = volumes
        if (list == null) Txt("Looking…", 14f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 10.dp))
        else list.forEach { volume ->
            LinkRow(Storage.shown(volume), "Open in Files") {
                opened = if (openFolder(context, volume.dir)) null
                    else "Android didn't open it from here. Open the Files app (or another file manager) and go to ${Storage.shown(volume)}."
            }
        }
        opened?.let { Txt(it, 13f, weight = 600, colour = colours.v, modifier = Modifier.padding(vertical = 8.dp)) }
        Txt("What is in it", 15f, weight = 700, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        val rows = listOf(
            "Games" to "Games from your iPhone or Google Drive, in a folder for each console, and the copies old iPhone games are played from. " +
                "A game copied here by hand is added the next time Kestrel Lab starts or looks for new games",
            "Drive" to "Google Drive downloads under way",
        ) + Storage.Kind.entries.map { it.folder to it.about + " (on this device)" }
        rows.forEach { (name, about) ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Txt(name, 14f, weight = 600)
                Txt(about, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            }
        }
        Txt("Saves, save states and the emulators' own files stay in Kestrel Lab's private storage, where emulators write to them quickly. " +
            "To take saves out or bring them in, use Save backup and the save import in Settings, Data.", 12f, weight = 500,
            colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 8.dp))
    }
}

/** Opens a folder of shared storage in the Files app. False when nothing on the device will. */
private fun openFolder(context: Context, dir: File): Boolean {
    dir.mkdirs()
    val id = Places.documentId(dir.path) ?: return false
    val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id)
    val tries = listOf(
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR),
        Intent(Intent.ACTION_VIEW, uri),
    )
    for (intent in tries) {
        val started = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.isSuccess
        if (started) return true
    }
    return false
}
