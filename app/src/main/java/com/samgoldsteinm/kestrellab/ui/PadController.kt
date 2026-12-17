package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.emulation.PadClient
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * Settings › Controls: this phone as a controller for Kestrel Lab on a PC, an iPhone or another Android. Pick one found
 * on the network, scan its QR code with the camera, or type the address shown with it, then the code it shows.
 */
@Composable
fun PadClientCard() {
    DisposableEffect(Unit) { PadClient.startLooking(); onDispose { PadClient.stopLooking() } }
    var codeFor by remember { mutableStateOf<String?>(null) }
    var typing by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    Card("Use this phone as a controller", "For Kestrel Lab on a PC, an iPhone or another Android on the same Wi-Fi. Turn on phones as controllers there, then pick it here and type the code it shows.") {
        if (PadClient.found.isEmpty()) Txt("Looking for Kestrel Lab on your network…", 14f, weight = 500, colour = Wafer.copy(alpha = 0.65f), modifier = Modifier.padding(vertical = 6.dp))
        PadClient.found.forEach { name ->
            Row(Modifier.fillMaxWidth().tap(12.dp) { codeFor = name }.padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(name, 15f, weight = 600, lines = 1, modifier = Modifier.weight(1f))
                Txt("Connect", 13f, weight = 600, colour = colours.v)
            }
        }
        // As the iPhone's "Scan its QR code": the code holds the address and the six digits, so nothing is typed.
        Txt("Scan its QR code", 13f, weight = 600, colour = colours.v, modifier = Modifier.tap(10.dp) { PadClient.dismiss(); scanning = true }.padding(vertical = 8.dp, horizontal = 4.dp))
        Txt("Type an address instead", 13f, weight = 600, colour = colours.v, modifier = Modifier.tap(10.dp) { typing = true }.padding(vertical = 8.dp, horizontal = 4.dp))
        PadClient.problem?.let { Txt(it, 13f, weight = 600, colour = colours.rose, modifier = Modifier.padding(vertical = 6.dp)) }
    }
    codeFor?.let { name ->
        CodeDialog("Connect to $name", "Type the 6-digit code shown on $name.", address = false, { codeFor = null }) { _, code -> PadClient.connectTo(name, code) }
    }
    if (scanning) androidx.compose.ui.window.Dialog({ scanning = false },
        androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        QrScanner({ scanning = false }) { link -> scanning = false; PadClient.connectAt(link, "") }
    }
    if (typing) CodeDialog("Connect by address", "The address and code shown with the other device's QR code.", address = true, { typing = false }) { address, code ->
        PadClient.connectAt(address, code)
    }
}

@Composable
private fun CodeDialog(title: String, text: String, address: Boolean, close: () -> Unit, connect: (String, String) -> Unit) {
    var where by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val style = TextStyle(fontFamily = Rounded, fontSize = 18.sp)
    AlertDialog(close, { TextButton({ close(); connect(where, code) }) { Txt("Connect", 15f, colour = colours.v) } },
        dismissButton = { TextButton(close) { Txt("Cancel", 15f) } },
        title = { Txt(title, 20f, weight = 800) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Txt(text, 14f, weight = 500, colour = Wafer.copy(alpha = 0.8f))
                if (address) OutlinedTextField(where, { where = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = style,
                    label = { Txt("Address", 13f, weight = 500) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(code, { next -> code = next.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), singleLine = true, textStyle = style,
                    label = { Txt("Code", 13f, weight = 500) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            }
        })
}

/**
 * The phone as a controller: the touch buttons of the console played on the other device (an Xbox pad's in its menus,
 * which has every button), with a card about it where a game's picture would be. Over everything else while connected.
 */
@Composable
fun PadControllerScreen() {
    var leaving by remember { mutableStateOf(false) }
    BackHandler { leaving = true }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val density = LocalDensity.current
        val direction = LocalLayoutDirection.current
        val size = IntSize(constraints.maxWidth, constraints.maxHeight)
        val cutout = WindowInsets.displayCutout
        val left = cutout.getLeft(density, direction)
        val right = cutout.getRight(density, direction)
        val top = cutout.getTop(density)
        val upright = size.height > size.width
        val system = PadClient.system ?: GameSystem.Xbox
        // Upright, the card takes the top and the buttons the rest, as a game's picture would. Sideways the buttons have the whole height.
        val cardBottom = if (upright) top + minOf((size.height - top) * 11 / 20, size.width * 9 / 10) else 0
        val bottom = size.height - with(density) { 12.dp.roundToPx() }
        val layout = remember(system, size, left, right, cardBottom, Prefs.padSize) {
            touchLayout(system, size, left.toFloat(), right.toFloat(), cardBottom.toFloat(), bottom.toFloat(), density.density, Prefs.padSize)
        }
        TouchPad(layout)
        val place = if (upright) with(density) { Modifier.align(Alignment.TopCenter).offset(y = top.toDp() + 24.dp) }
            else Modifier.align(Alignment.TopCenter).padding(top = 18.dp)
        Column(place.widthIn(max = 360.dp).glass(18.dp, 0.4f).padding(16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            val connected = PadClient.phase == PadClient.Phase.Connected
            Txt(if (connected) "Playing on ${PadClient.other}" else "Connecting to ${PadClient.other}…", 17f, weight = 800, lines = 2)
            if (connected) Txt(when {
                PadClient.player == 0 -> "Waiting for a free player"
                PadClient.system != null -> "Player ${PadClient.player} · ${PadClient.system?.label}"
                else -> "Player ${PadClient.player} · in the menus"
            }, 14f, weight = 600, colour = colours.v, lines = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (connected) Pill("Menu") { PadClient.guide() }
                Pill("Disconnect") { PadClient.disconnect() }
            }
            if (connected) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // A Wii game there: this phone is its Remote, pointing and moving. Elsewhere its motion goes with the switch.
                if (PadClient.aims) Pill("Recenter") { PadClient.recenter(); com.samgoldsteinm.kestrellab.App.notice = "Pointer centred" }
                else Pill(if (PadClient.sendsMotion) "Motion on" else "Motion off", Modifier.semantics { role = Role.Switch; toggleableState = ToggleableState(PadClient.sendsMotion) }) {
                    PadClient.motion(!PadClient.sendsMotion)
                }
            }
            if (connected && PadClient.aims) Txt("Hold this phone flat, its top edge toward the screen. Point at the middle and tap Recenter to line up the pointer.",
                12f, weight = 500, colour = Wafer.copy(alpha = 0.7f), lines = 3)
        }
    }
    if (leaving) Ask("Stop being a controller?", "This phone leaves ${PadClient.other}.", "Disconnect", { leaving = false }) { PadClient.disconnect() }
}
