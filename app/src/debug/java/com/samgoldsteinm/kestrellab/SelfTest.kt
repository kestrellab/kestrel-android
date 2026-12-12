package com.samgoldsteinm.kestrellab

import android.app.Activity
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.util.Log
import com.samgoldsteinm.kestrellab.emulation.Native
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.ui.DeckStyle
import com.samgoldsteinm.kestrellab.ui.Palette
import com.samgoldsteinm.kestrellab.ui.TileStyle
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The whole app put through its paces on the CI's emulator (tools/selftest.sh), with test programs we wrote ourselves
 * (tools/make_test_roms.py). Started with `--es selftest all` or `--es selftest phone`. Every line it logs is either a
 * check that passed, a FAIL, or a SHOT: the script takes a picture of the screen at each of those.
 */
object SelfTest {
    private fun say(text: String) = Log.i("KESTREL_TEST", text)
    private var failures = 0

    private fun check(what: String, ok: Boolean, seen: Any? = null) {
        if (!ok) failures++
        say("${if (ok) "pass" else "FAIL"} $what${if (seen == null) "" else " ($seen)"}")
    }

    private suspend fun shot(name: String) {
        delay(1200)
        say("SHOT $name")
        delay(4500)
    }

    private suspend fun wait(seconds: Int, until: () -> Boolean): Boolean {
        repeat(seconds * 10) { if (until()) return true; delay(100) }
        return until()
    }

    fun begin(activity: Activity) {
        val what = activity.intent.getStringExtra("selftest") ?: return
        activity.intent.removeExtra("selftest")
        KestrelApp.scope.launch {
            try {
                if (what == "all") everything() else upright()
            } catch (e: Throwable) {
                failures++
                say("FAIL ${Log.getStackTraceString(e).replace('\n', ' ')}")
            }
            say("DONE $failures")
        }
    }

    private suspend fun everything() {
        shot("01-empty")
        TestFolder.fill()
        Library.addFolder(DocumentsContract.buildTreeDocumentUri("${KestrelApp.context.packageName}.test", "root"))
        wait(40) { Library.games.size >= TestFolder.EXPECTED && Library.progress == null }
        check("a folder's games are found, with zips and folders inside it", Library.games.size == TestFolder.EXPECTED, Library.games.size)
        check("a zipped game is found", Library.games.any { it.entry != null })
        check("every console is recognised", Library.systems.size == GameSystem.entries.size, Library.systems)
        check("a text file and a disc track are not taken for games", Library.games.none { it.title == "notes" || it.title == "track" })
        Library.games.take(9).forEach { Library.markPlayed(it.id); delay(5) }
        val known = Library.games.first { it.title == "Micro Mages" }
        Art.lookAgain(known)
        check("a cover is found online", wait(25) { Art.file(known.id).exists() })

        for (deck in DeckStyle.entries) {
            Prefs.deck = deck
            shot("02-home-${deck.name}")
        }
        Prefs.deck = DeckStyle.Spotlight
        for (tiles in TileStyle.entries) {
            Prefs.tiles = tiles
            Prefs.palette = Palette.entries[tiles.ordinal + 1]
            shot("03-tiles-${tiles.name}")
        }
        Prefs.tiles = TileStyle.Plain
        Prefs.palette = Palette.Neon
        Prefs.touchGrid = true
        shot("04-grid")
        Prefs.touchGrid = false
        App.open(Page.HomeDesign); shot("05-home-design"); App.back()
        App.open(Page.Settings); shot("06-settings"); App.back()
        App.open(Page.Icons); shot("07-icons"); App.back()
        App.quickMenu = true; shot("08-quick-menu"); App.quickMenu = false

        for (system in GameSystem.entries) play(Library.games.first { it.system == system && it.fileName.startsWith("selftest") })
        val zipped = Library.games.first { it.entry != null }
        Session.play(zipped)
        check("a zipped game starts", wait(20) { Session.stage == Session.Stage.Playing }, Session.problem)
        leave()
        App.open(Page.GameDetails(Library.games.first { it.fileName == "selftest.nes" }.id)); shot("20-game-page"); App.back()
    }

    private suspend fun play(game: Game) {
        val name = game.system.label
        Session.play(game, fresh = true)
        if (!wait(20) { Session.stage != Session.Stage.Loading }) return check("$name starts", false, "still loading")
        check("$name starts", Session.stage == Session.Stage.Playing, if (Session.stage == Session.Stage.Failed) Session.problem else Native.coreName())
        if (Session.stage != Session.Stage.Playing) return leave()
        delay(1500)
        val from = Native.frames()
        val began = System.nanoTime()
        delay(3000)
        val rate = (Native.frames() - from) / ((System.nanoTime() - began) / 1e9)
        // The emulator translates every ARM instruction, which halves the two most exact cores. Too fast is always wrong.
        check("$name keeps its speed", rate in (if (game.system == GameSystem.Nes || game.system == GameSystem.Snes) 22.0 else 55.0)..63.0, "%.1f frames a second".format(rate))
        val colour = middle()
        say("$name shows #%06X, loudest sample %d".format(colour, Native.peak()))
        if (game.system != GameSystem.GameBoy && game.system != GameSystem.GameBoyColor) check("$name shows its blue", blue(colour), "#%06X".format(colour))
        if (game.system == GameSystem.Nes || game.system == GameSystem.GameBoy) check("$name is heard", Native.peak() > 500, Native.peak())
        shot("10-play-${game.system.id}")

        Session.save()
        check("$name saves its state", wait(10) { SaveStates.list(game.id).any { !it.automatic } })
        if (game.system == GameSystem.Nes) {
            // Its A button turns the screen red for good: pressing it, and going back to before it was pressed.
            Pads.touch(Pad.A)
            delay(400)
            Pads.touch(0)
            check("a touch button reaches the game", red(middle()), "#%06X".format(middle()))
            Session.load(SaveStates.list(game.id).first { !it.automatic })
            delay(800)
            check("loading a state goes back", blue(middle()), "#%06X".format(middle()))
            Session.pause()
            delay(300)
            val still = Native.frames()
            shot("11-pause")
            check("pausing stops the game", Native.frames() == still)
            Session.resume()
            delay(500)
            check("and resuming starts it", Native.frames() > still)
        } else {
            Session.pause()
            Session.load(SaveStates.list(game.id).first { !it.automatic })
            check("$name loads its state", wait(5) { !Session.paused }, App.notice)
        }
        leave()
        check("$name keeps its place", SaveStates.automatic(game.id) != null)
        Session.play(game)
        check("$name continues there", wait(20) { Session.stage == Session.Stage.Playing } && App.notice?.contains("couldn't") != true, App.notice)
        delay(1500)
        check("$name shows the same picture there", middle() == colour, "#%06X".format(middle()))
        leave()
    }

    private suspend fun leave() {
        Session.leave()
        delay(1800)
    }

    private fun middle(): Int {
        val data = Native.picture() ?: return 0
        return data[3 + data[0] * (data[1] / 2) + data[0] / 2] and 0xFFFFFF
    }

    private fun blue(colour: Int) = (colour and 255) > 150 && (colour shr 16) < 100
    private fun red(colour: Int) = (colour shr 16) > 120 && (colour and 255) < 100

    /** The screen turned upright, as on a phone. */
    private suspend fun upright() {
        wait(20) { Library.games.isNotEmpty() }
        delay(3000)
        shot("30-phone-home")
        Prefs.tiles = TileStyle.Card
        shot("31-phone-cards")
        Prefs.tiles = TileStyle.Plain
        App.open(Page.GameDetails(Library.games.first { it.fileName == "selftest.nes" }.id)); shot("32-phone-game"); App.back()
        for (system in listOf(GameSystem.Snes, GameSystem.Genesis)) {
            Session.play(Library.games.first { it.system == system && it.fileName.startsWith("selftest") })
            wait(20) { Session.stage != Session.Stage.Loading }
            delay(1500)
            // This is a new start of the app, continuing from a state the last one saved: nothing is left over in memory.
            check("${system.label} continues with its picture after a restart", blue(middle()), "#%06X".format(middle()))
            shot("33-phone-${system.id}")
            if (system == GameSystem.Snes) { Session.pause(); shot("34-phone-pause") }
            leave()
        }
    }
}

class TestFolder : DocumentsProvider() {
    companion object {
        private val root get() = File(KestrelApp.context.filesDir, "selftest")
        private val names = listOf("Amber Circuit", "Bright Harbor", "Copper Wings", "Distant Orchard", "Ember Trail", "Falling Lanterns",
            "Glass Canyon", "Hollow Tide", "Iron Meadow", "Juniper Gate", "Kite Season", "Lantern Keep", "Moss & Stone", "Night Ferry",
            "Open Water", "Paper Kingdom", "Quiet Engine", "River Signal")
        /** Free games by their makers, by name only: the test programs under them, to see a real cover being found. */
        private val known = listOf("nes" to "Nova the Squirrel (World) (Aftermarket) (Unl)", "nes" to "Micro Mages (World) (Aftermarket) (Unl)")
        const val EXPECTED = 5 + 1 + 18 + 2 + 1

        fun fill() {
            val assets = KestrelApp.context.assets
            root.deleteRecursively()
            File(root, "More/Deeper").mkdirs()
            val programs = assets.list("selftest")!!.map { it to assets.open("selftest/$it").readBytes() }
            for ((name, data) in programs) File(root, name).writeBytes(data)
            File(root, "selftest.gbc").writeBytes(programs.first { it.first.endsWith(".gb") }.second)
            names.forEachIndexed { i, title ->
                val (name, data) = programs[i % programs.size]
                File(root, "More/$title (USA).${name.substringAfterLast('.')}").writeBytes(data)
            }
            for ((ending, title) in known) File(root, "More/$title.$ending").writeBytes(programs.first { it.first.endsWith(".$ending") }.second)
            ZipOutputStream(File(root, "More/Deeper/Zipped Comet (Europe).zip").outputStream()).use {
                it.putNextEntry(ZipEntry("readme.txt")); it.write("hello".toByteArray()); it.closeEntry()
                it.putNextEntry(ZipEntry("Zipped Comet (Europe).sfc")); it.write(programs.first { p -> p.first.endsWith(".sfc") }.second); it.closeEntry()
            }
            File(root, "notes.md").writeText("# Not a game\n".repeat(100))
            File(root, "track.bin").writeBytes(ByteArray(4096))
        }
    }

    override fun onCreate() = true
    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: arrayOf("root_id"))

    private fun file(id: String) = if (id == "root") root else File(root, id)
    private val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)

    private fun MatrixCursor.add(id: String) {
        val file = file(id)
        newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, file.name)
            .add(Document.COLUMN_MIME_TYPE, if (file.isDirectory) Document.MIME_TYPE_DIR else "application/octet-stream")
            .add(Document.COLUMN_SIZE, file.length())
    }

    override fun queryDocument(id: String, projection: Array<out String>?): Cursor = MatrixCursor(projection ?: columns).apply { add(id) }

    override fun queryChildDocuments(parent: String, projection: Array<out String>?, order: String?): Cursor =
        MatrixCursor(projection ?: columns).apply {
            file(parent).list().orEmpty().sorted().forEach { add(if (parent == "root") it else "$parent/$it") }
        }

    override fun isChildDocument(parent: String, id: String) = parent == "root" || id.startsWith("$parent/")
    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.MODE_READ_ONLY)
}
