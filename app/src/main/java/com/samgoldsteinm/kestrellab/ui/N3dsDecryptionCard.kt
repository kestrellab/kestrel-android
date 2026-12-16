package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.emulation.N3dsDecryption
import com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.Phase
import com.samgoldsteinm.kestrellab.library.N3ds
import com.samgoldsteinm.kestrellab.library.N3dsCrypto
import kotlinx.coroutines.launch

/**
 * The card shown while Kestrel Lab decrypts an encrypted 3DS game, before it starts (the iPhone's N3DSDecryptionView):
 * progress, Cancel, Continue, a seed file to add when the game needs one; and, without the player's keys, how to add them.
 */
@Composable
fun N3dsDecryptionCard() {
    N3dsDecryption.noKeys?.let { game ->
        Ask("This 3DS game is encrypted",
            "Add aes_keys.txt in Settings › System files › Nintendo 3DS (the keys dumped from your own 3DS). Kestrel Lab then decrypts ${game.title} " +
                "on this device, once, and starts it.", "System files", { N3dsDecryption.noKeys = null }) { App.open(Page.SystemFiles) }
    }
    com.samgoldsteinm.kestrellab.library.VitaLicense.locked?.let { game ->
        val close = { com.samgoldsteinm.kestrellab.library.VitaLicense.locked = null }
        Ask("This Vita game is encrypted",
            "This copy is protected (it has an sce_pfs folder) and came without its license. Add your license for it, its .rif or work.bin " +
                "file or its zRIF code, in Vita License on the game's page: Kestrel Lab's Vita emulator then decrypts it as it installs it. " +
                "A copy decrypted on your Vita or in Vita3K also works.", "Vita License", close) { close(); App.open(Page.VitaLicense(game.id)) }
    }
    val job = N3dsDecryption.job ?: return
    val scope = rememberCoroutineScope()
    var seedProblem by remember(job) { mutableStateOf<String?>(null) }
    val pickSeed = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            if (N3dsDecryption.addSeeds(uris)) {
                seedProblem = null
                job.start()
            } else {
                seedProblem = "That isn't a seed file. Pick the .dat named after the game's title ID (16 letters and digits), or a seeddb.bin."
            }
        }
    }
    val close = { if (!job.running) N3dsDecryption.job = null }
    val failure = job.failure
    val headline = when (job.phase) {
        Phase.Running -> "Decrypting ${job.game.title}"
        Phase.Stopping -> "Stopping…"
        Phase.Finished -> "${job.game.title} is ready"
        Phase.Paused -> "Decryption paused"
        Phase.Failed -> "Kestrel Lab couldn't decrypt ${job.game.title}"
    }
    val detail = when (job.phase) {
        Phase.Running -> when {
            job.resuming -> "Continuing where it stopped. Keep Kestrel Lab open; you can cancel and continue later."
            job.restarts -> "Kestrel Lab decrypts this game once, with your 3DS keys. Keep Kestrel Lab open until it finishes."
            else -> "Kestrel Lab decrypts this game once, with your 3DS keys. Keep Kestrel Lab open; you can cancel and continue later."
        }
        Phase.Stopping -> "Kestrel Lab stops after the current block. You can continue later."
        Phase.Finished -> "Starting the game…"
        Phase.Paused -> if (job.restarts) "Press Continue, or Play later, to decrypt the game again from the start."
            else "Press Continue, or Play later: Kestrel Lab continues where it stopped."
        Phase.Failed -> failure?.let(N3ds::explain).orEmpty()
    }
    val needsSeed = job.phase == Phase.Failed && failure?.status == N3dsCrypto.NEEDS_SEED
    val retryable = job.phase == Phase.Paused ||
        (job.phase == Phase.Failed && failure?.status in setOf(N3dsCrypto.IO, N3dsCrypto.NO_SPACE, N3dsCrypto.NO_MEMORY))
    AlertDialog(close, properties = DialogProperties(dismissOnClickOutside = false, dismissOnBackPress = !job.running),
        confirmButton = {
            Row {
                when {
                    job.running -> TextButton({ job.cancel() }, enabled = job.phase == Phase.Running) { Txt("Cancel", 15f) }
                    job.phase == Phase.Finished -> {}
                    else -> {
                        TextButton(close) { Txt("Close", 15f) }
                        if (needsSeed) TextButton({ runCatching { pickSeed.launch(arrayOf("*/*")) } }) { Txt("Add seed file", 15f, colour = colours.v) }
                        else if (retryable) TextButton({ job.start() }) { Txt(if (job.phase == Phase.Paused) "Continue" else "Try again", 15f, colour = colours.v) }
                    }
                }
            }
        },
        title = { Txt(headline, 20f, weight = 800) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                if (job.phase != Phase.Failed) {
                    LinearProgressIndicator({ job.progress }, Modifier.fillMaxWidth(), color = colours.v, trackColor = Color.White.copy(alpha = 0.15f))
                    Txt("${(job.progress * 100).toInt()}%", 15f, weight = 700)
                }
                Txt(detail, 15f, weight = 500, colour = Wafer.copy(alpha = 0.8f))
                if (job.phase == Phase.Failed && !failure?.detail.isNullOrEmpty())
                    Txt(failure!!.detail, 11f, weight = 500, colour = Wafer.copy(alpha = 0.55f))
                seedProblem?.let { Txt(it, 14f, weight = 600, colour = colours.rose) }
            }
        })
}
