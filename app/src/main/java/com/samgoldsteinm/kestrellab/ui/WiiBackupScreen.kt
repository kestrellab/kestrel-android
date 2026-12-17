package com.samgoldsteinm.kestrellab.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.AddOns
import com.samgoldsteinm.kestrellab.library.BootMiiNand
import com.samgoldsteinm.kestrellab.library.WiiImportPlan
import com.samgoldsteinm.kestrellab.library.WiiNand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

/** The import's state, kept while the page is left: what it is doing, the plan to review, what it said. */
object WiiImport {
    var working by mutableStateOf<String?>(null)
    var plan by mutableStateOf<WiiImportPlan?>(null)
    val choices = mutableStateListOf<Boolean>()
    var message by mutableStateOf<String?>(null)
    var changes by mutableIntStateOf(0)

    private val resolver get() = KestrelApp.context.contentResolver

    private fun fail(problem: Throwable) {
        if (problem !is WiiNand.Problem) AppLog.write("wii", "Wii system import failed: $problem")
        finish(problem.message ?: "The import couldn't be finished.")
    }

    private fun finish(text: String?) {
        working = null
        plan = null
        choices.clear()
        changes++
        text?.let { message = it }
        KestrelApp.scope.launch(Dispatchers.IO) { File(KestrelApp.context.getExternalFilesDir(null) ?: KestrelApp.context.cacheDir, "Wii import").deleteRecursively() }
    }

    /** A BootMii backup: nand.bin and keys.bin, told apart by their sizes. */
    fun backup(uris: List<Uri>) {
        working = "Decrypting your backup…"
        message = null
        KestrelApp.scope.launch {
            val made = withContext(Dispatchers.IO) {
                runCatching {
                    val sized = uris.map { uri -> uri to (runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: 0L) }
                    val nand = sized.firstOrNull { BootMiiNand.isNandSize(it.second) }
                        ?: throw WiiNand.Problem("Choose the nand.bin from a BootMii backup (about 528 MB) and the keys.bin saved with it.")
                    val keys = sized.firstOrNull { it.first != nand.first && it.second == BootMiiNand.KEYS_SIZE.toLong() }
                        ?.let { resolver.openInputStream(it.first)?.use { s -> s.readBytes() } }
                    val folder = WiiNand.scratch()
                    resolver.openFileDescriptor(nand.first, "r")!!.use { descriptor ->
                        FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
                            BootMiiNand.extract(nand.second, { offset, out, at, count ->
                                val buffer = java.nio.ByteBuffer.wrap(out, at, count)
                                var position = offset
                                while (buffer.hasRemaining()) { val n = channel.read(buffer, position); if (n <= 0) throw WiiNand.Problem("The nand.bin can't be read."); position += n }
                            }, keys, folder)
                        }
                    }
                    WiiImportPlan.make(folder)
                }
            }
            made.fold(::review, ::fail)
        }
    }

    /** A NAND folder already unpacked from the player's Wii: copied in, then compared. */
    fun folder(tree: Uri) {
        working = "Reading the NAND folder…"
        message = null
        KestrelApp.scope.launch {
            val made = withContext(Dispatchers.IO) {
                runCatching {
                    val files = AddOns.walk(tree)
                    val prefix = listOf("", "Wii/", "User/Wii/").firstOrNull { p -> files.any { it.first.startsWith(p + "title/") } }
                        ?: throw WiiNand.Problem("This folder isn't a Wii NAND. Choose the folder that holds title, shared2 and sys (in Dolphin, the Wii folder inside its user folder).")
                    val folder = WiiNand.scratch()
                    val wanted = files.filter { it.first.startsWith(prefix) && it.first.removePrefix(prefix).substringBefore('/') in WiiNand.importedFolders }
                    AddOns.checkSpace(wanted.sumOf { it.third }, folder)
                    for ((path, uri, size) in wanted) AddOns.copy(uri, File(folder, path.removePrefix(prefix)), size) {}
                    WiiImportPlan.make(folder)
                }
            }
            made.fold(::review, ::fail)
        }
    }

    private fun review(made: WiiImportPlan) {
        when {
            made.newFiles.isEmpty() && made.conflicts.isEmpty() -> finish("Kestrel Lab already has everything in this backup.")
            made.conflicts.isEmpty() -> { plan = made; apply() }
            else -> {
                plan = made
                choices.clear()
                choices.addAll(made.conflicts.map { it.useBackup })
                working = null
            }
        }
    }

    fun apply() {
        val plan = plan ?: return finish(null)
        plan.conflicts.forEachIndexed { i, conflict -> choices.getOrNull(i)?.let { conflict.useBackup = it } }
        working = "Importing…"
        KestrelApp.scope.launch {
            val text = withContext(Dispatchers.IO) {
                val outcome = plan.apply()
                WiiNand.markImported()
                buildList {
                    add("${outcome.added} files added.")
                    if (outcome.replaced > 0) add("${outcome.replaced} files replaced; Kestrel Lab's copies are in its Wii import backups folder.")
                    if (outcome.kept > 0) add("${outcome.kept} kept as they were.")
                    if (outcome.failed > 0) add("${outcome.failed} files couldn't be written.")
                    if (WiiNand.miiChannelInstalled()) add("The Mii Channel is ready.") else if (!plan.hasMiiChannel) add("This backup has no Mii Channel.")
                }.joinToString(" ")
            }
            finish(text)
        }
    }

    fun cancel() = finish(null)
}

/** Settings › System files › Wii: the player's own Wii's Miis, saves and channels, such as the Mii Channel. */
@Composable
fun WiiBackupScreen() {
    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) WiiImport.backup(uris) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(WiiImport::folder) }
    val mii by produceState(false, WiiImport.changes) { value = withContext(Dispatchers.IO) { WiiNand.miiChannelInstalled() } }
    val busy = WiiImport.working != null || WiiImport.plan != null
    fun start(action: () -> Unit) {
        if (busy) return
        if (App.playing != null) { WiiImport.message = "Close the game that's open first, then import."; return }
        runCatching(action)
    }
    SettingsPage("Wii system backup") {
        Txt("This has to come from your own Wii. Kestrel Lab never downloads Wii system software, firmware or keys, and never connects to Nintendo. Everything is unpacked on this device.",
            14f, weight = 500, colour = Wafer.copy(alpha = 0.75f))
        WiiImport.working?.let { Txt(it, 15f, weight = 700, colour = colours.v) }
        WiiImport.message?.let { Txt(it, 15f, weight = 600) }
        Card("Import", "Files Kestrel Lab doesn't have are added. Saves and Miis it already has are only replaced if you choose to, and anything replaced is kept in its Wii import backups folder. Each Wii game gets the Miis, and the saves it doesn't have yet, when it starts.") {
            Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
                Txt("BootMii backup", 15f, weight = 700)
                Txt("On your Wii, start BootMii from the Homebrew Channel and choose Backup. It saves nand.bin and keys.bin to the SD card. Copy both to this device, then choose them here together.",
                    12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            }
            LinkRow("Choose nand.bin and keys.bin…") { start { pickBackup.launch(arrayOf("*/*")) } }
            Column(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
                Txt("Extracted NAND folder", 15f, weight = 700)
                Txt("A NAND folder you already unpacked from your own Wii, for example Dolphin's Wii folder after Tools › Manage NAND › Import BootMii NAND Backup. Choose the folder that holds title, shared2 and sys.",
                    12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
            }
            LinkRow("Choose a NAND folder…") { start { pickFolder.launch(null) } }
        }
        if (mii) Card("Mii Channel", "Miis you make there are given to your Wii games when they start, so Wii Sports, Mario Kart Wii and other games see them.") {
            GlassTile(Icons.Outlined.Face, "Open Mii Channel", Modifier.fillMaxWidth().padding(vertical = 8.dp)) { if (App.playing == null) Session.play(WiiNand.miiChannel()) }
        }
    }
    val plan = WiiImport.plan
    if (plan != null && WiiImport.working == null) AlertDialog({}, confirmButton = {
        Row {
            TextButton({ WiiImport.cancel() }) { Txt("Cancel", 15f) }
            TextButton({ WiiImport.apply() }) { Txt("Import", 15f, colour = colours.v) }
        }
    }, title = { Txt("Before importing", 20f, weight = 800) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Txt("${plan.newFiles.size} new files will be added. These differ from what Kestrel Lab already has: choose which to take from the backup. Anything you don't switch on stays as it is.",
                14f, weight = 500, colour = Wafer.copy(alpha = 0.8f))
            Txt("USE THE BACKUP'S COPY", 12f, weight = 800, colour = Wafer.copy(alpha = 0.6f))
            plan.conflicts.forEachIndexed { i, conflict ->
                Row(Modifier.fillMaxWidth().tap(12.dp) { if (i < WiiImport.choices.size) WiiImport.choices[i] = !WiiImport.choices[i] }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(conflict.title, 15f, weight = 600)
                        Txt(conflict.detail, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f))
                    }
                    Switch(WiiImport.choices.getOrElse(i) { false }, { on -> if (i < WiiImport.choices.size) WiiImport.choices[i] = on })
                }
            }
        }
    })
}

/** The library's Wii shelf: the Mii Channel from the player's own imported Wii system backup, as on the iPhone's home screen. */
@Composable
fun MiiChannelButton(modifier: Modifier = Modifier) {
    val mii by produceState(false, WiiImport.changes) { value = withContext(Dispatchers.IO) { WiiNand.miiChannelInstalled() } }
    if (!mii) return
    Row(modifier.tap(18.dp, lift = 1.03f) { if (App.playing == null) Session.play(WiiNand.miiChannel()) }.raised(18.dp, 8.dp)
        .height(44.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        androidx.compose.material3.Icon(Icons.Outlined.Face, null, Modifier.size(20.dp), androidx.compose.ui.graphics.Color.White)
        Txt("Open Mii Channel", 15f, weight = 800, lines = 1)
    }
}
