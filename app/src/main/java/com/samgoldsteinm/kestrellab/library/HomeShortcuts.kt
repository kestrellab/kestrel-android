package com.samgoldsteinm.kestrellab.library

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.samgoldsteinm.kestrellab.App
import com.samgoldsteinm.kestrellab.GameShortcutDoor
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.emulation.AppLog
import com.samgoldsteinm.kestrellab.emulation.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * One game on the Android home screen, as the iPhone puts one on its Home Screen: a shortcut with the game's cover and
 * name that starts it straight away. Also the last few games played, when the player holds Kestrel Lab's icon.
 * A shortcut carries the game's id, and its file name and console for a game that was added again from another place.
 */
object HomeShortcuts {
    const val ACTION = "com.samgoldsteinm.kestrellab.PLAY"
    const val GAME = "game"
    const val FILE = "file"
    const val SYSTEM = "system"
    private const val RECENT = 4
    private const val ICON = 432 // an adaptive icon's 108 dp at xxxhdpi

    /** Where a shortcut points. */
    data class Target(val id: String, val file: String?, val system: String?)

    fun target(intent: Intent?): Target? {
        if (intent?.action != ACTION) return null
        val id = intent.getStringExtra(GAME) ?: return null
        return Target(id, intent.getStringExtra(FILE), intent.getStringExtra(SYSTEM))
    }

    /** The game a shortcut points to: the same one, or the same file on the same console added again elsewhere. */
    fun find(games: List<Game>, target: Target): Game? = games.firstOrNull { it.id == target.id }
        ?: if (target.file == null || target.system == null) null
        else games.filter { it.fileName == target.file && it.system.id == target.system }.singleOrNull()

    fun shortcutId(game: Game) = "game-${game.id}"

    fun canPin(context: Context) = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

    /** The intent a shortcut holds: to the small door that hands it on to the app, whatever is open. */
    fun intent(context: Context, game: Game): Intent = Intent(context, GameShortcutDoor::class.java).setAction(ACTION)
        .putExtra(GAME, game.id).putExtra(FILE, game.fileName).putExtra(SYSTEM, game.system.id)

    private suspend fun info(context: Context, game: Game, rank: Int = 0): ShortcutInfoCompat {
        val icon = withContext(Dispatchers.IO) { icon(Art.file(game.id).takeIf { it.exists() }, game.title) }
        return ShortcutInfoCompat.Builder(context, shortcutId(game))
            .setShortLabel(game.title.take(24).ifBlank { "Game" })
            .setLongLabel(game.title.ifBlank { "Game" })
            .setIcon(IconCompat.createWithAdaptiveBitmap(icon))
            .setIntent(intent(context, game))
            .setRank(rank)
            .build()
    }

    /** Asks the launcher to place the game on the home screen; Android shows its own box to confirm. */
    fun pin(context: Context, game: Game) {
        if (!canPin(context)) { App.notice = "This device's home screen doesn't take shortcuts from apps."; return }
        KestrelApp.scope.launch {
            val ok = runCatching { ShortcutManagerCompat.requestPinShortcut(context, info(context, game), null) }
                .onFailure { AppLog.write("shortcuts", "placing ${game.title} failed: ${it.message}") }.getOrDefault(false)
            if (!ok) App.notice = "${game.title} couldn't be put on the home screen."
        }
    }

    /**
     * The game's cover filling a square, which the launcher cuts to its own shape; or, with no cover, the first letter of
     * its name on Kestrel's violet.
     */
    private fun icon(cover: File?, title: String): Bitmap {
        val out = Bitmap.createBitmap(ICON, ICON, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val picture = cover?.let { file ->
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val shorter = minOf(info.size.width, info.size.height)
                    if (shorter > ICON) {
                        val scale = ICON.toFloat() / shorter
                        decoder.setTargetSize(max(1, (info.size.width * scale).toInt()), max(1, (info.size.height * scale).toInt()))
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
        }
        if (picture != null) {
            // The middle of the cover, as large as fills the square; for tall box art, its upper part, where the picture is.
            val side = minOf(picture.width, picture.height)
            val left = (picture.width - side) / 2
            val top = ((picture.height - side) * 0.3f).toInt()
            canvas.drawBitmap(picture, Rect(left, top, left + side, top + side), Rect(0, 0, ICON, ICON), Paint(Paint.FILTER_BITMAP_FLAG))
            picture.recycle()
        } else {
            canvas.drawColor(0xFF5B3FD6.toInt())
            val letter = title.trim().firstOrNull()?.uppercase() ?: "?"
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE; textSize = ICON * 0.4f; textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(letter, ICON / 2f, ICON / 2f - (paint.descent() + paint.ascent()) / 2, paint)
        }
        return out
    }

    /**
     * A shortcut was opened: its game starts, or a plain sentence says why not and the library is shown. A game being
     * played is left first, its place kept as when the player exits it; one online with friends is not left like that.
     */
    fun received(intent: Intent?): Boolean {
        val target = target(intent) ?: return false
        intent?.action = null // not again when Android makes the window again
        KestrelApp.scope.launch {
            snapshotFlow { Library.loaded }.first { it }
            open(target)
        }
        return true
    }

    private fun open(target: Target) {
        val game = find(Library.games, target)
        AppLog.write("shortcuts", "a home screen shortcut opened " + (game?.let { "${it.system.label} game '${it.fileName}'" } ?: "a game no longer in the library"))
        if (game == null) {
            if (App.playing == null) App.pages.clear()
            App.notice = "That game is no longer in the library. Add it again, then put it on the home screen again."
            return
        }
        val playing = App.playing
        when {
            playing?.id == game.id -> if (Session.paused) Session.resume()
            playing != null && Session.online != null -> App.notice = "Leave the online game first, then open ${game.title}."
            else -> {
                if (playing != null) Session.leave()
                App.pages.clear()
                App.quickMenu = false
                Session.play(game)
            }
        }
        runCatching { ShortcutManagerCompat.reportShortcutUsed(KestrelApp.context, shortcutId(game)) }
    }

    /**
     * Keeps the shortcuts that show when the player holds the app's icon as the last games played, and the names of placed
     * shortcuts as the games are called now. Watches the library for as long as the app runs.
     */
    private var keeping = false

    fun keep(context: Context) {
        if (keeping) return
        keeping = true
        KestrelApp.scope.launch {
            snapshotFlow { Library.quickPlay(null, RECENT).filter { it.lastPlayedAt != null }.map { Triple(it.id, it.title, it.lastPlayedAt) } to Library.games.map { it.id to it.title } }
                .distinctUntilChanged()
                .collect { (recent, all) ->
                    runCatching {
                        val games = recent.mapNotNull { (id) -> Library.game(id) }
                        val infos = games.mapIndexed { rank, game -> info(context, game, rank) }
                        ShortcutManagerCompat.setDynamicShortcuts(context, infos)
                        // Placed shortcuts take a game's new name; those of games no longer in the library still say why when tapped.
                        val names = all.toMap()
                        val placed = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                        val renamed = placed.mapNotNull { shortcut ->
                            val id = shortcut.id.removePrefix("game-")
                            val name = names[id] ?: return@mapNotNull null
                            if (shortcut.longLabel?.toString() == name) null else Library.game(id)?.let { info(context, it) }
                        }
                        if (renamed.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, renamed)
                    }.onFailure { AppLog.write("shortcuts", "the app icon's shortcuts couldn't be set: ${it.message}") }
                }
        }
    }
}
