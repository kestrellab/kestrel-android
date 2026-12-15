package com.samgoldsteinm.kestrellab.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.BuildConfig
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.Library
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What's new: docs/whats-new.md, which the build puts in the app (assets/whats-new.md) and which is also each release's
 * notes. It opens by itself once after an update, and from Settings › About. Lines the player hasn't seen are marked New.
 */
object WhatsNew {
    private val store by lazy { KestrelApp.context.getSharedPreferences("whatsNew", Context.MODE_PRIVATE) }
    private const val BUILD = "lastSeenBuild"
    private const val READ = "read"

    /** The lines marked New on the page now open; worked out as it opens, before they count as read. */
    var fresh by mutableStateOf<Set<Int>>(emptySet())
        private set

    fun items(): List<String> = runCatching {
        WhatsNewNotes.items(KestrelApp.context.assets.open("whats-new.md").bufferedReader().readText())
    }.getOrDefault(emptyList())

    /** At start, once the library is loaded: opens the page after an update. Not in the self-test build. */
    suspend fun atStart() {
        if (BuildConfig.BUILD_TYPE == "debug") return
        val items = withContext(Dispatchers.IO) { items() }
        if (items.isEmpty()) return
        val seen = if (store.contains(BUILD)) store.getInt(BUILD, 0) else null
        val returning = Library.games.isNotEmpty() || Library.data.folders.isNotEmpty()
        val fresh = WhatsNewNotes.fresh(items, read())
        if (WhatsNewNotes.opens(seen, BuildConfig.VERSION_CODE, returning, fresh.size)) open(items)
        else markRead(items)
    }

    /** Opens the page; from Settings too. */
    fun open(items: List<String> = items()) {
        fresh = WhatsNewNotes.fresh(items, read())
        markRead(items)
        App.open(Page.WhatsNew)
    }

    private fun read(): Set<String>? = store.getStringSet(READ, null)

    private fun markRead(items: List<String>) {
        store.edit().putInt(BUILD, BuildConfig.VERSION_CODE).putStringSet(READ, items.map(WhatsNewNotes::mark).toSet()).apply()
    }
}

/** The page: what is new first, then everything before it. A controller moves line by line, and B or Continue closes it. */
@Composable
fun WhatsNewScreen() {
    val items by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { WhatsNew.items() } }
    val fresh = WhatsNew.fresh
    var all by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    SettingsPage("What's new") {
        Txt("Kestrel Lab ${BuildConfig.VERSION_NAME}, build ${BuildConfig.VERSION_CODE}." +
            if (fresh.isNotEmpty()) " Lines marked New arrived since you last looked." else "", 14f, weight = 500, colour = Wafer.copy(alpha = 0.7f))
        val (new, earlier) = items.withIndex().partition { it.index in fresh }
        if (new.isNotEmpty()) Card("New") {
            new.forEachIndexed { at, item -> NoteRow(item.value, true, if (at == 0) Modifier.focusRequester(first) else Modifier) }
        }
        if (earlier.isNotEmpty()) Card(if (new.isEmpty()) "Recent changes" else "Before") {
            val shown = if (all) earlier else earlier.take(12)
            shown.forEachIndexed { at, item -> NoteRow(item.value, false, if (at == 0 && new.isEmpty()) Modifier.focusRequester(first) else Modifier) }
            if (!all && earlier.size > shown.size) LinkRow("Show all ${earlier.size}") { all = true }
        }
        BrandButton("Continue", Modifier.fillMaxWidth()) { App.back() }
    }
    LaunchedEffect(items.isNotEmpty()) { if (items.isNotEmpty()) runCatching { first.requestFocus() } }
}

@Composable
private fun NoteRow(text: String, new: Boolean, modifier: Modifier) {
    // Pressable only so a controller can stop on each line and the page scrolls along.
    Row(modifier.fillMaxWidth().tap(10.dp, lift = 1.01f) {}.padding(vertical = 7.dp), Arrangement.spacedBy(10.dp), Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).background(colours.v.copy(alpha = 0.8f), RoundedCornerShape(3.dp)).padding(3.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            if (new) Txt("NEW", 10f, weight = 900, colour = colours.graphite,
                modifier = Modifier.background(colours.v, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 1.dp))
            Txt(text, 14f, weight = 500, colour = Color.White.copy(alpha = 0.85f))
        }
    }
}
