package com.samgoldsteinm.kestrellab.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.runtime.LaunchedEffect
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.music.MenuTrack
import com.samgoldsteinm.kestrellab.music.Music
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.samgoldsteinm.kestrellab.KestrelApp
import kotlinx.coroutines.delay

/** How the device connects, as the status row shows it. */
enum class Link(val label: String) {
    Offline("No connection"), Wifi("Wi-Fi"), Mobile("Mobile data"), Wired("Wired");

    companion object {
        /** Wi-Fi wins over mobile data and a cable over both, as Android itself prefers them. */
        fun of(wifi: Boolean, mobile: Boolean, wired: Boolean) = when {
            wired -> Wired
            wifi -> Wifi
            mobile -> Mobile
            else -> Offline
        }
    }
}

/** The battery as the status row shows it. */
data class Battery(val percent: Int, val charging: Boolean) {
    /** How much of the drawn battery is filled, in fifths, so a small change doesn't make it twitch. */
    val fill: Float get() = (Math.round(percent.coerceIn(0, 100) / 20f) / 5f).coerceAtLeast(if (percent > 0) 0.1f else 0f)
    val low: Boolean get() = !charging && percent <= 15

    companion object {
        /** From Android's battery broadcast's numbers; null when the device has no battery (a TV box). */
        fun of(level: Int, scale: Int, status: Int, present: Boolean): Battery? {
            if (!present || level < 0 || scale <= 0) return null
            return Battery((level * 100 + scale / 2) / scale, status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
        }
    }
}

/**
 * Brightness, the device's volume and keeping the screen on, so a controller can change them without the phone's own
 * controls, as on the iPhone. Brightness and Keep awake last until the app is closed; they change only Kestrel Lab's
 * window, never the device's setting.
 */
object SystemControls {
    /** Kestrel Lab's own brightness, 0 to 1, or null to follow the device's. */
    var brightness by mutableStateOf<Float?>(null)
    var keepAwake by mutableStateOf(false)
    private val audio get() = KestrelApp.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** The brightness shown: Kestrel Lab's own, or the device's setting as near as it can be read. */
    fun shownBrightness(): Float = brightness ?: runCatching {
        Settings.System.getInt(KestrelApp.context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
    }.getOrDefault(0.5f).coerceIn(0f, 1f)

    /** A step up or down, as the shoulder buttons give it. */
    fun nudgeBrightness(by: Float) { brightness = (shownBrightness() + by).coerceIn(0.02f, 1f) }

    /** The device's media volume, 0 to 1, as last looked at (refresh). */
    var volume by mutableFloatStateOf(0f)
        private set

    fun changeVolume(value: Float) {
        runCatching {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(value.coerceIn(0f, 1f) * max), 0)
        }
        refresh()
    }

    /** Looks at the device's volume again: its own buttons may have changed it. */
    fun refresh() {
        volume = runCatching {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (max > 0) audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat() else 0f
        }.getOrDefault(0f)
    }
}

/** Puts the brightness and Keep awake into effect on the app's window. Composed once, under everything. */
@Composable
fun ScreenControls() {
    val activity = LocalContext.current as? Activity ?: return
    val level = SystemControls.brightness
    DisposableEffect(level) {
        val window = activity.window
        window.attributes = window.attributes.apply { screenBrightness = level ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        onDispose { }
    }
    // The window's top view, so it adds to what the screens ask for themselves (a game, a transfer) without undoing it.
    val awake = SystemControls.keepAwake
    DisposableEffect(awake) {
        activity.window.decorView.keepScreenOn = awake
        onDispose { activity.window.decorView.keepScreenOn = false }
    }
}

/** The battery, as broadcast by Android, while something shows it. Null when there is no battery. */
@Composable
private fun rememberBattery(): Battery? {
    val context = LocalContext.current
    var battery by remember { mutableStateOf<Battery?>(null) }
    DisposableEffect(Unit) {
        fun read(intent: Intent?) {
            intent ?: return
            battery = Battery.of(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1),
                intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1), intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true))
        }
        val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = read(intent) }
        read(ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return battery
}

/** How the device connects now, while something shows it. */
@Composable
private fun rememberLink(): Link {
    val context = LocalContext.current
    var link by remember { mutableStateOf(Link.Offline) }
    DisposableEffect(Unit) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        fun of(capabilities: NetworkCapabilities?) = if (capabilities == null) Link.Offline else Link.of(
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI), capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        link = runCatching { of(manager.getNetworkCapabilities(manager.activeNetwork)) }.getOrDefault(Link.Offline)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { link = of(capabilities) }
            override fun onLost(network: Network) { link = Link.Offline }
        }
        val watching = runCatching { manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper())) }.isSuccess
        onDispose { if (watching) runCatching { manager.unregisterNetworkCallback(callback) } }
    }
    return link
}

private fun Link.icon(): ImageVector = when (this) {
    Link.Offline -> Icons.Rounded.WifiOff
    Link.Wifi -> Icons.Rounded.Wifi
    Link.Mobile -> Icons.Rounded.SignalCellularAlt
    Link.Wired -> Icons.Rounded.SettingsEthernet
}

/** The time, the connection and the battery in one row: in the quick menu and along the console grid's top. */
@Composable
fun StatusRow(modifier: Modifier = Modifier, large: Boolean = false) {
    val context = LocalContext.current
    val time by produceState("") {
        while (true) {
            value = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
            // On the minute, so it never lags the phone's own clock.
            delay(60_000L - System.currentTimeMillis() % 60_000L + 50L)
        }
    }
    val link = rememberLink()
    val battery = rememberBattery()
    val text = if (large) 17f else 14f
    Row(modifier, Arrangement.spacedBy(if (large) 12.dp else 10.dp), Alignment.CenterVertically) {
        Txt(time, text, weight = 700, lines = 1)
        Icon(link.icon(), link.label, Modifier.size(if (large) 19.dp else 17.dp), Color.White.copy(alpha = if (link == Link.Offline) 0.55f else 0.9f))
        if (battery != null) Row(Modifier.semantics(mergeDescendants = true) {
            contentDescription = "Battery ${battery.percent} percent" + if (battery.charging) ", charging" else ""
        }, Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            BatteryGlyph(battery, Modifier.size(if (large) 26.dp else 23.dp, if (large) 13.dp else 12.dp))
            Txt("${battery.percent}%", text - 2f, weight = 600, colour = Color.White.copy(alpha = 0.85f), lines = 1)
        }
    }
}

/** Kestrel's battery: a rounded body filled in fifths, the theme's colour while charging and rose when it runs low. */
@Composable
private fun BatteryGlyph(battery: Battery, modifier: Modifier) {
    val p = colours
    Canvas(modifier) {
        val nub = size.width * 0.08f
        val body = Size(size.width - nub - 1.dp.toPx(), size.height)
        val line = 1.4.dp.toPx()
        val round = CornerRadius(size.height * 0.28f)
        drawRoundRect(Color.White.copy(alpha = 0.75f), Offset(line / 2, line / 2), Size(body.width - line, body.height - line), round, style = Stroke(line))
        drawRoundRect(Color.White.copy(alpha = 0.75f), Offset(body.width + 1.dp.toPx(), size.height * 0.3f), Size(nub, size.height * 0.4f), CornerRadius(nub / 2))
        val inset = line + 1.2.dp.toPx()
        val inner = Size((body.width - inset * 2) * battery.fill, body.height - inset * 2)
        val tint = when { battery.charging -> p.v; battery.low -> p.rose; else -> Color.White }
        if (inner.width > 0f) drawRoundRect(tint, Offset(inset, inset), inner, CornerRadius(size.height * 0.14f))
    }
}

/** A level the quick menu and the pause menu change: its icon, its name, how far it is, and a slider. */
@Composable
fun LevelRow(icon: ImageVector, title: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f, change: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth().glass(14.dp, 0.1f, lifted = false).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, Modifier.size(16.dp), colours.v)
            Txt(title, 12f, lines = 1)
            Spacer(Modifier.weight(1f))
            Txt("${Math.round(value * 100)}%", 11f, colour = Wafer.copy(alpha = 0.6f))
        }
        KestrelSlider(value, range, title, change)
    }
}

/** The menus' music: on or off, its level, and the next track, without going to its page. */
@Composable
fun MusicControls() {
    val tracks = MenuTrack.entries.map { it.name to it.label } + Music.songs.map { it.choice to it.name }
    val playing = tracks.firstOrNull { it.first == Prefs.musicTrack }?.second ?: MenuTrack.Glass.label
    SwitchRow("Menu music", if (Prefs.music) "Playing $playing" else "Off", Prefs.music) { Prefs.music = it }
    if (Prefs.music) {
        LevelRow(Icons.Rounded.MusicNote, "Music", Prefs.musicLevel, 0.05f..1f) { Prefs.musicLevel = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Next track") {
                val at = tracks.indexOfFirst { it.first == Prefs.musicTrack }
                Prefs.musicTrack = tracks[(at + 1) % tracks.size].first
            }
            Pill("All music") { App.quickMenu = false; App.open(Page.MenuMusic) }
        }
    }
}

/** The quick menu's levels and switches: brightness, the device's volume, the games' sound, the music, the menus' sounds and Keep awake. */
@Composable
fun QuickControls() {
    LaunchedEffect(Unit) {
        // The device's own buttons may change its volume while the menu is open.
        while (true) {
            SystemControls.refresh()
            delay(1000)
        }
    }
    LevelRow(Icons.Rounded.BrightnessMedium, "Brightness", SystemControls.shownBrightness()) { SystemControls.brightness = it.coerceAtLeast(0.02f) }
    if (SystemControls.brightness != null) Pill("Use the device's brightness") { SystemControls.brightness = null }
    LevelRow(Icons.AutoMirrored.Rounded.VolumeUp, "Volume", SystemControls.volume) { SystemControls.changeVolume(it) }
    LevelRow(Icons.Rounded.SportsEsports, "Game sound", Prefs.volume) { Prefs.volume = it }
    MusicControls()
    // The menus' clicks as a controller moves through them (MenuSounds); 0 is off.
    LevelRow(Icons.Rounded.GraphicEq, "Sounds", Prefs.soundLevel) { Prefs.soundLevel = if (it < 0.03f) 0f else it }
    SwitchRow("Keep awake", "The screen stays on until Kestrel Lab is closed.", SystemControls.keepAwake) { SystemControls.keepAwake = it }
}

/** Android's status bar hidden while this shows, the status row taking its place; a swipe brings it back for a moment. */
@Composable
fun HideStatusBar() {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(Unit) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.statusBars())
        onDispose { bars.show(WindowInsetsCompat.Type.statusBars()) }
    }
}
