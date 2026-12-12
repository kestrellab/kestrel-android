package com.samgoldsteinm.kestrellab.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.R

/** The icons to choose from. Each is another door to the same app in the manifest, and only one is open at a time. */
enum class IconChoice(val picture: Int, val palette: Palette?) {
    Kestrel(R.drawable.icon_kestrel, Palette.Neon), Neon(R.drawable.icon_neon, null), Dusk(R.drawable.icon_dusk, Palette.Dusk),
    Daybreak(R.drawable.icon_daybreak, null), Crimson(R.drawable.icon_crimson, Palette.Crimson), Sakura(R.drawable.icon_sakura, Palette.Sakura),
    Emerald(R.drawable.icon_emerald, Palette.Emerald), Arctic(R.drawable.icon_arctic, Palette.Arctic), Onyx(R.drawable.icon_onyx, Palette.Onyx);

    private fun door(context: Context) = ComponentName(context, "com.samgoldsteinm.kestrellab.Icon$name")

    private fun isOpen(context: Context) = when (context.packageManager.getComponentEnabledSetting(door(context))) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> this == Kestrel
        else -> false
    }

    fun use(context: Context) {
        fun set(icon: IconChoice, on: Boolean) = context.packageManager.setComponentEnabledSetting(icon.door(context),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        // The new one first, so the app is never without a way in.
        set(this, true)
        entries.filter { it != this && it.isOpen(context) }.forEach { set(it, false) }
    }

    companion object {
        fun current(context: Context) = entries.firstOrNull { it.isOpen(context) } ?: Kestrel
    }
}

object KestrelIcons {
    val context: Context get() = KestrelApp.context
    /** The icon that goes with a theme, used when the icon matched the theme before. */
    fun matching(palette: Palette) { IconChoice.entries.firstOrNull { it.palette == palette }?.use(context) }
}

@Composable
fun IconsScreen() {
    var current by remember { mutableStateOf(IconChoice.current(KestrelIcons.context)) }
    Aurora()
    Column(Modifier.fillMaxSize().windowInsetsPadding(barInsets()).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 620.dp).padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(18.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { App.back() }
                Txt("App icon", 24f, weight = 800)
            }
            IconChoice.entries.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { icon ->
                        val shape = RoundedCornerShape(26.dp)
                        Column(Modifier.weight(1f).tap(26.dp) { icon.use(KestrelIcons.context); current = icon }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape)
                                .border(if (icon == current) 3.dp else 1.dp, Color.White.copy(alpha = if (icon == current) 1f else 0.15f), shape)) {
                                Image(painterResource(icon.picture), icon.name, Modifier.fillMaxSize())
                            }
                            Txt(icon.name, 13f, weight = if (icon == current) 800 else 600)
                        }
                    }
                }
            }
            Txt("The home screen can take a moment to show the new icon, and an old shortcut may need to be placed again.", 13f, weight = 500,
                colour = Color.White.copy(alpha = 0.6f))
        }
    }
}
