package com.samgoldsteinm.kestrellab.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.emulation.LogFiles
import com.samgoldsteinm.kestrellab.emulation.Reports
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A game that didn't start: its cover, what went wrong in plain words, the way back, and for anyone who wants to send it
 * to us, Send report (Android's share sheet) and the technical details folded away under Details, with Copy.
 */
@Composable
fun GameProblem(game: Game) {
    val context = LocalContext.current
    val start = remember { FocusRequester() }
    var open by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val message = Session.problem
    // What the app and the emulator wrote while this game tried to start; read once, off the main thread.
    val details by produceState("", game.id) { value = withContext(Dispatchers.IO) { AppLog.sinceGameStart() } }
    // Settings › Crash reports keeps it too.
    LaunchedEffect(game.id, message) {
        // An emulator this build doesn't have isn't a crash.
        if (game.system.experimental && message == com.samgoldsteinm.kestrellab.emulation.Experimental.unavailable(game.system)) return@LaunchedEffect
        com.samgoldsteinm.kestrellab.emulation.CrashReports.record(com.samgoldsteinm.kestrellab.emulation.CrashReport.Kind.NoStart, game, message, "lib${com.samgoldsteinm.kestrellab.emulation.Session.core.ifEmpty { game.system.core }}_libretro.so")
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Aurora()
        Column(Modifier.windowInsetsPadding(barInsets()).verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 460.dp)
            .glass(24.dp, 0.4f).padding(22.dp), Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                GameArt(game, Modifier.size(64.dp).clip(RoundedCornerShape(15.dp)), pixels = 200, star = false)
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Txt("COULDN'T START", 12f, weight = 800, spacing = 1.6f, colour = colours.v)
                    Txt(game.title, 22f, weight = 800, lines = 2)
                }
            }
            Txt(message, 15f, weight = 500, colour = Color.White.copy(alpha = 0.82f))
            BrandButton("Back to the library", Modifier.fillMaxWidth().focusRequester(start)) { Session.leave() }
            QuietButton("Send report", Modifier.fillMaxWidth()) {
                Reports.share(game.system.label, game.title, message, "", attachLog = true, more = details)
            }
            Txt("Opens Android's share sheet, with this message, the details below and the app's log. You see it before it goes.",
                12f, weight = 500, colour = Wafer.copy(alpha = 0.55f))
            if (details.isNotEmpty()) {
                Txt(if (open) "Details ▴" else "Details ▾", 13f, weight = 700, colour = Wafer.copy(alpha = 0.7f),
                    modifier = Modifier.tap(10.dp) { open = !open }.padding(vertical = 8.dp, horizontal = 4.dp))
                if (open) {
                    Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                        .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(10.dp)) {
                        Txt(details, 11f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
                    }
                    Txt(if (copied) "Copied" else "Copy", 13f, weight = 700, colour = colours.v,
                        modifier = Modifier.tap(10.dp) { copy(context, message + "\n\n" + details); copied = true }.padding(vertical = 8.dp, horizontal = 4.dp))
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { start.requestFocus() } }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Kestrel Lab problem", LogFiles.scrub(text)))
}
