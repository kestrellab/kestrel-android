package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.VitaLicense
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Counts license changes, so the tile and the page read them again. */
private var licenseChanges by mutableIntStateOf(0)

private fun words(source: VitaLicense.Source?) = when (source) {
    VitaLicense.Source.Attached -> "Attached"
    VitaLicense.Source.Included -> "Included with game"
    null -> "Optional"
}

/** The Vita game page's license tile: shown when the game's .vpk has a retail content ID. */
@Composable
fun VitaLicenseTile(game: Game) {
    val state by produceState<Pair<VitaLicense.Package, VitaLicense.Source?>?>(null, game.id, licenseChanges) {
        value = withContext(Dispatchers.IO) { VitaLicense.read(game)?.takeIf { it.identity.contentId != null }?.let { it to VitaLicense.source(it) } }
    }
    val (_, source) = state ?: return
    GlassTile(Icons.Outlined.Key, if (source == null) "Add Vita License" else "Vita License", Modifier.fillMaxWidth(), words(source)) {
        App.open(Page.VitaLicense(game.id))
    }
}

/** A Vita game's license, as the iPhone's sheet has it: a file, a zRIF code, or taking the attached one away. */
@Composable
fun VitaLicenseScreen(id: String) {
    val game = Library.game(id) ?: return
    val scope = rememberCoroutineScope()
    val state by produceState<Pair<VitaLicense.Package, VitaLicense.Source?>?>(null, id, licenseChanges) {
        value = withContext(Dispatchers.IO) { VitaLicense.read(game)?.let { it to VitaLicense.source(it) } }
    }
    var code by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    fun apply(work: (VitaLicense.Identity) -> Unit) {
        val identity = state?.first?.identity ?: return
        saving = true
        problem = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) { runCatching { work(identity) } }
            saving = false
            outcome.exceptionOrNull()?.let { problem = (it as? VitaLicense.Problem)?.message ?: "The license couldn’t be saved." } ?: run {
                code = ""
                licenseChanges++
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { u -> apply { VitaLicense.attach(u, it) } } }

    SettingsPage("Vita License") {
        val now = state
        if (now == null || now.first.identity.contentId == null) {
            Txt(if (now == null) game.title else now.first.identity.title, 18f, weight = 800, lines = 2)
            Txt("This game does not have a retail Vita content ID.", 15f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
            return@SettingsPage
        }
        val (pack, source) = now
        Card(pack.identity.title) {
            Txt(pack.identity.contentId!!, 13f, weight = 600, colour = Wafer.copy(alpha = 0.6f), modifier = Modifier.padding(top = 8.dp))
            Txt(words(source), 15f, weight = 600, colour = if (source != null) colours.v else Wafer.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 8.dp))
        }
        Card("License file", "Choose your .rif or work.bin for this edition. The attached license stays on this device.") {
            LinkRow("Choose License File") { if (!saving) runCatching { pick.launch(arrayOf("*/*")) } }
        }
        Card("zRIF code") {
            OutlinedTextField(code, { code = it; problem = null }, Modifier.fillMaxWidth().padding(vertical = 8.dp), placeholder = { Txt("Paste your zRIF code", 15f, weight = 500) },
                singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (code.isNotBlank()) LinkRow("Save License") { if (!saving) code.let { text -> apply { VitaLicense.attach(text, it) } } }
        }
        if (source == VitaLicense.Source.Attached) Card("Attached") {
            LinkRow("Remove Attached License") { if (!saving) apply { VitaLicense.removeAttached(it) } }
        }
        problem?.let { Txt(it, 14f, weight = 600, colour = colours.rose) }
        if (pack.protected) Txt(
            if (source == null) "This game is protected. Attach its license above (its work.bin file or zRIF code). Kestrel Lab's Vita emulator then decrypts it as it installs it, the first time you press Play. A copy decrypted on your Vita or in Vita3K also works."
            else "Press Play: Kestrel Lab's Vita emulator decrypts the game with this license as it installs it, the first time. It needs free space for the whole game.",
            14f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
    }
}
