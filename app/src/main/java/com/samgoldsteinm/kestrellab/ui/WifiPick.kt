package com.samgoldsteinm.kestrellab.ui

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.Page
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.SystemFiles
import com.samgoldsteinm.kestrellab.sync.Consoles
import com.samgoldsteinm.kestrellab.sync.Drive
import com.samgoldsteinm.kestrellab.sync.Held
import com.samgoldsteinm.kestrellab.sync.Offer
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.sync.Source
import com.samgoldsteinm.kestrellab.sync.Cloud
import com.samgoldsteinm.kestrellab.sync.Syncer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The consoles, then what one of them has: its system files first, then its games.

/** "12 games · 2 system files" */
fun amount(games: Int, files: Int) = listOfNotNull(
    if (games > 0) "$games ${if (games == 1) "game" else "games"}" else null,
    if (files > 0) "$files system ${if (files == 1) "file" else "files"}" else null,
).joinToString(" · ")

private fun sized(context: Context, what: String, size: Long) = "$what · ${Formatter.formatShortFileSize(context, size)}"

/** The space a console's games and files would take here: what is on this device already takes none. */
private fun toCome(context: Context, of: List<Offer>): String {
    val missing = of.filter { !it.here }
    return if (missing.isEmpty()) "All on this device" else Formatter.formatShortFileSize(context, missing.sumOf { it.size }) + if (missing.size < of.size) " to add" else ""
}

// Kept between visits, so coming back from a console finds the list where it was.
private val getScroll = LazyListState()
private val driveScroll = LazyListState()
private val cloudScroll = LazyListState()
private val sendScroll = LazyListState()
private val cloudSendScroll = LazyListState()

/** What the iPhone has, to be brought here. Marks are kept in Share, so they last from one console to the next. */
@Composable
fun WifiGetScreen(system: String?, drive: Boolean = false, cloud: Boolean = false) {
    val from: Source = if (cloud) Cloud else if (drive) Drive else Share
    val holder: Syncer = if (cloud) Cloud else Share
    val context = LocalContext.current
    val offers = from.offers
    var deleting by remember { mutableStateOf<Offer?>(null) }
    val marked = offers.filter { it.key in from.picked }
    val shown = if (system == null) offers else offers.filter { it.system == system }
    val open = shown.filter { !it.here && it.key !in from.wants }
    PickPage(if (system == null) (if (cloud) "From your other devices" else if (drive) "From Google Drive" else "iPhone to Android") else Consoles.label(system), if (system == null) (if (cloud) cloudScroll else if (drive) driveScroll else getScroll) else remember(system) { LazyListState() }, top = {
        // For everything at once, only what can be played here: the rest can be many gigabytes for later.
        val these = if (system != null) open else open.filter { it.playable }
        if (these.isNotEmpty()) {
            val all = these.all { it.key in from.picked }
            Pill(if (all) "Unmark all" else if (system != null) "Mark all" else "Mark all that play here") { from.pick(these, !all) }
        }
    }, bottom = {
        val busy = from.status
        if (marked.isNotEmpty() || busy != null) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (marked.isNotEmpty()) {
                    val consoles = marked.distinctBy { it.system }.size
                    Txt("${marked.size} marked · ${Formatter.formatShortFileSize(context, marked.sumOf { it.size })}", 15f, weight = 700, lines = 1)
                    Txt(if (consoles == 1) "From 1 console" else "From $consoles consoles", 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), lines = 1)
                }
                if (busy != null) Txt(busy, 12f, weight = 600, lines = 2)
            }
            if (marked.isNotEmpty()) {
                Pill("Clear") { from.pick(marked, false) }
                Choice("Add", true, height = 42.dp) { from.receive(marked) }
            }
        }
    }) {
        if (offers.isEmpty()) item { Quiet(from.nothing) }
        if (system == null) {
            consoles(offers.groupBy { it.system }, { of -> of.count { it.key in from.picked } }, "marked",
                { of -> amount(of.count { it.game != null }, of.count { it.game == null }) + " · " + toCome(context, of) }) { App.open(Page.WifiGet(it, drive, cloud)) }
        } else {
            if (shown.isNotEmpty()) item(key = "total") { Total(amount(shown.count { it.game != null }, shown.count { it.game == null }) + " · " + toCome(context, shown)) }
            if (GameSystem.of(system) == null && shown.any { it.game != null })
                item { Quiet("This version doesn't play these yet. What you add is kept on this device for a version that does.") }
            val (files, games) = shown.partition { it.game == null }
            section("BIOS and firmware", files.size)
            items(files, key = { it.key }) { offer -> OfferRow(from, holder, offer) { deleting = offer } }
            section("Games", games.size)
            items(games, key = { it.key }) { offer -> OfferRow(from, holder, offer) { deleting = offer } }
        }
    }
    deleting?.let { offer -> Ask("Delete ${offer.title}?", "It is deleted from this device only.", "Delete", { deleting = null }) { holder.discard(offer.key); Drive.recount() } }
}

@Composable
private fun OfferRow(from: Source, holder: Syncer, offer: Offer, delete: () -> Unit) {
    val context = LocalContext.current
    val marked = offer.key in from.picked
    val waiting = !offer.here && offer.key in from.wants
    val row = Modifier.fillMaxWidth()
    Row((if (offer.here || waiting) row else row.tap(12.dp, lift = 1.01f) { from.pick(listOf(offer), !marked) }).padding(vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Mark(offer.here || marked, faint = offer.here)
        Column(Modifier.weight(1f)) {
            Txt(offer.title, 15f, weight = 600, lines = 2)
            Txt(Formatter.formatShortFileSize(context, offer.size) + when {
                offer.here -> " · On this device"
                waiting -> " · ${from.waiting(offer)}"
                offer.game != null && offer.console != null && !offer.playable -> " · Several files: kept until a later version plays it"
                else -> ""
            }, 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), lines = 2)
        }
        if (waiting) Pill("Cancel") { from.unwant(offer.key) }
        if (offer.here && holder.extra(offer.key)) Pill("Delete", action = delete)
    }
}

/**
 * What is here, to be sent to the iPhone, or with `cloud` to the Cloud Sync folder for the other devices. A switch counts at
 * once. Cloud Sync sends all the BIOS and system files by itself (its own switch), so only games are chosen for it.
 */
@Composable
fun WifiSendScreen(system: String?, cloud: Boolean = false) {
    val context = LocalContext.current
    val to: Syncer = if (cloud) Cloud else Share
    val games = remember(Library.data) { Library.games.filter { !it.inParts }.sortedBy { it.title.lowercase() } }
    val held by produceState(emptyList<Held>(), SystemFiles.changed, Share.offers) { value = if (cloud) emptyList() else withContext(Dispatchers.IO) { Share.held() } }
    PickPage(if (system == null) (if (cloud) "Send to your other devices" else "Android to iPhone") else Consoles.label(system),
        if (system == null) (if (cloud) cloudSendScroll else sendScroll) else remember(system) { LazyListState() }) {
        if (games.isEmpty() && held.isEmpty()) item { Quiet(if (cloud) "There are no games on this device to send yet." else "There are no games or system files on this device to send yet.") }
        if (system == null) {
            if (cloud && games.isNotEmpty()) item(key = "about") {
                Txt("Chosen games go to the sync folder with the next sync, smallest first, and your other devices can add them. " +
                    "Games you don't choose are only listed there: one goes when another device asks for it.", 13f, weight = 500,
                    colour = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(bottom = 8.dp))
            }
            val all: List<Any> = games + held
            consoles(all.groupBy { if (it is Game) it.system.id else (it as Held).system },
                { of -> of.count { if (it is Game) it.id in to.sending else (it as Held).id in to.sendingFiles } }, if (cloud) "chosen" else "shared",
                { of -> of.count { it is Held }.let { files -> sized(context, amount(of.size - files, files), of.sumOf { if (it is Game) it.size else (it as Held).size }) } }) { App.open(Page.WifiSend(it, cloud)) }
        } else {
            val files = held.filter { it.system == system }
            val mine = games.filter { it.system.id == system }
            if (files.size + mine.size > 0) item(key = "total") { Total(sized(context, amount(mine.size, files.size), mine.sumOf { it.size } + files.sumOf { it.size })) }
            section("BIOS and firmware", files.size)
            items(files, key = { "file:" + it.id }) { file ->
                SwitchRow(file.title, Formatter.formatShortFileSize(context, file.size), file.id in to.sendingFiles) { to.sendFiles(listOf(file.id), it) }
            }
            section("Games", mine.size)
            items(mine, key = { it.id }) { game ->
                val sent = game.id in to.sending
                Row(Modifier.fillMaxWidth().tap(12.dp, lift = 1.01f) { to.send(listOf(game), !sent) }.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    GameArt(game, Modifier.size(38.dp, 50.dp).clip(RoundedCornerShape(7.dp)), star = false)
                    Column(Modifier.weight(1f)) {
                        Txt(game.title, 15f, weight = 600, lines = 1)
                        Txt(Formatter.formatShortFileSize(context, game.size), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), lines = 1)
                    }
                    KestrelSwitch(sent)
                }
            }
        }
    }
}

@Composable
private fun PickPage(title: String, scroll: LazyListState, top: @Composable () -> Unit = {}, bottom: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    Aurora()
    Column(Modifier.fillMaxSize().windowInsetsPadding(barInsets()), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            GlassButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { App.back() }
            Txt(title, 24f, weight = 800, modifier = Modifier.weight(1f), lines = 1)
            top()
        }
        LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth().weight(1f), scroll, PaddingValues(horizontal = 24.dp, vertical = 12.dp), content = content)
        Box(Modifier.widthIn(max = 720.dp)) { bottom() }
    }
}

private fun <T> LazyListScope.consoles(all: Map<String, List<T>>, chosen: (List<T>) -> Int, word: String, detail: (List<T>) -> String, open: (String) -> Unit) {
    items(all.keys.sortedWith(Consoles.order), key = { it }) { id ->
        val of = all.getValue(id)
        val count = chosen(of)
        Row(Modifier.padding(vertical = 5.dp).fillMaxWidth().tap(16.dp, lift = 1.01f) { open(id) }.glass(16.dp, 0.22f).padding(horizontal = 16.dp, vertical = 12.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(Consoles.label(id), 16f, weight = 700, lines = 1)
                Txt(detail(of), 12f, weight = 500, colour = Wafer.copy(alpha = 0.6f), lines = 1)
            }
            if (count > 0) Txt("$count $word", 12f, Modifier.background(colours.brand, RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 4.dp), 800, lines = 1)
            Txt("›", 20f, weight = 700, colour = Color.White.copy(alpha = 0.5f))
        }
    }
}

private fun LazyListScope.section(title: String, count: Int) {
    if (count > 0) item(key = "section $title") {
        Txt(title.uppercase(), 12f, weight = 800, spacing = 1.2f, colour = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    }
}

/** How much a whole console is, at the top of its page. */
@Composable
private fun Total(text: String) = Txt(text, 14f, weight = 700, modifier = Modifier.padding(vertical = 4.dp))

@Composable
private fun Mark(on: Boolean, faint: Boolean) {
    val base = Modifier.size(26.dp)
    Box(if (on && !faint) base.background(colours.brand, CircleShape) else base.border(1.5.dp, Color.White.copy(alpha = if (faint) 0.25f else 0.5f), CircleShape), Alignment.Center) {
        if (on) Icon(Icons.Rounded.Check, if (faint) "On this device" else "Marked", Modifier.size(17.dp), Color.White.copy(alpha = if (faint) 0.5f else 1f))
    }
}

@Composable
private fun Quiet(text: String) = Txt(text, 14f, weight = 500, colour = Wafer.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 8.dp))
