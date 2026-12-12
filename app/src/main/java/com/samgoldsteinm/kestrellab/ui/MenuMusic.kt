package com.samgoldsteinm.kestrellab.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Prefs
import com.samgoldsteinm.kestrellab.music.MenuTrack
import com.samgoldsteinm.kestrellab.music.Music
import com.samgoldsteinm.kestrellab.music.Song

@Composable
fun MenuMusicScreen() {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(Music::add) }
    var renaming by remember { mutableStateOf<Song?>(null) }
    var deleting by remember { mutableStateOf<Song?>(null) }
    DisposableEffect(Unit) { onDispose { Music.stopTrying() } }
    SettingsPage("Menu music") {
        Card("Menu music", "Only in the menus: it stops when a game starts, and stays quiet while another app plays music or this device is on silent or vibrate.") {
            SwitchRow("Music", "", Prefs.music) { Prefs.music = it }
            if (Prefs.music) SliderRow("Volume", "${(Prefs.musicLevel * 100).toInt()}%", Prefs.musicLevel, 0.05f..1f) { Prefs.musicLevel = it }
        }
        Card("Built in", "Made by Kestrel Lab itself, so they take no space. A new one needs a moment.") {
            MenuTrack.entries.forEach { track ->
                ChoiceRow(track.label, track.detail, Prefs.musicTrack == track.name) { Prefs.musicTrack = track.name; Prefs.music = true }
            }
        }
        Card("Your music", "Up to ${Music.LIMIT} songs: MP3, M4A, AAC, WAV, OGG or FLAC. Each is copied into Kestrel Lab, and repeats.") {
            Music.songs.forEach { song ->
                Column(Modifier.padding(bottom = 8.dp)) {
                    ChoiceRow(song.name, "", Prefs.musicTrack == song.choice) { Prefs.musicTrack = song.choice; Prefs.music = true }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(if (Music.trying == song.id) "Stop" else "Listen") { Music.toggleTrying(song) }
                        Pill("Rename") { renaming = song }
                        Pill("Delete") { deleting = song }
                    }
                }
            }
            if (Music.songs.size < Music.LIMIT) LinkRow("Add a song") {
                runCatching { pick.launch(arrayOf("audio/*")) }.onFailure { App.notice = "This device has no file picker." }
            }
        }
    }
    renaming?.let { song ->
        var name by remember(song) { mutableStateOf(song.name) }
        AlertDialog({ renaming = null }, { TextButton({ Music.rename(song, name); renaming = null }) { Txt("Rename", 15f) } },
            dismissButton = { TextButton({ renaming = null }) { Txt("Cancel", 15f) } }, title = { Txt("Rename song", 20f, weight = 800) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, textStyle = TextStyle(fontFamily = Rounded, fontSize = 16.sp)) })
    }
    deleting?.let { song ->
        Ask("Delete ${song.name}?", "Kestrel Lab's copy is deleted. Your own file stays where it is.", "Delete", { deleting = null }) { Music.delete(song) }
    }
}
