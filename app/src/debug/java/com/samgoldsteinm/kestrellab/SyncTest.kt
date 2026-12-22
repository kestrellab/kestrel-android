package com.samgoldsteinm.kestrellab

import android.app.Activity
import android.net.Uri
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.sync.Cloud
import com.samgoldsteinm.kestrellab.sync.ConsoleSlots
import com.samgoldsteinm.kestrellab.sync.DriveGames
import com.samgoldsteinm.kestrellab.sync.Dropbox
import com.samgoldsteinm.kestrellab.sync.Google
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The self-test's "sync" part: saves and sync as on the iPhone. Console save folders and memory cards (sync/ConsoleSlots.kt)
 * going both ways through Cloud Sync, with Dropbox as the place (sync/Dropbox.kt) against a stand-in of ours (TestDropbox):
 * its sign-in, its flat app folder, a pass that runs out, a busy answer; a save changed on two devices, chosen between on
 * the Cloud Sync page; and games from anywhere in Google Drive (sync/DriveGames.kt) against the Drive stand-in. No real
 * account is used: those need a player's.
 */
object SyncTest {
    private fun say(text: String) = Log.i("KESTREL_TEST", text)
    private var failures = 0
    private lateinit var screen: Activity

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

    private fun nodes(): List<SemanticsNode> {
        val found = mutableListOf<SemanticsNode>()
        fun add(node: SemanticsNode) { found += node; node.children.forEach(::add) }
        fun walk(view: View) {
            if (view is androidx.compose.ui.node.RootForTest) add(view.semanticsOwner.unmergedRootSemanticsNode)
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(screen.window.decorView)
        return found
    }

    private fun words(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    private fun shown(text: String) = nodes().any { node -> words(node).any { text in it } }

    private suspend fun press(label: String): Boolean {
        val node = nodes().lastOrNull { node -> words(node).any { it == label } } ?: return false
        val box = node.boundsInWindow
        val began = android.os.SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, box.center.x, box.center.y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            screen.window.decorView.dispatchTouchEvent(event)
            event.recycle()
            delay(60)
        }
        delay(900)
        return true
    }

    // ---- The iPhone, as its sync writes the folder ----------------------------------------------------------------------

    private const val PHONE = "5E4D3C2B-1111-4222-8333-444455556666"
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun blob(data: ByteArray) = JSONObject(mapOf("hash" to sha(data), "size" to data.size))
    private fun keyOf(system: String, program: ByteArray) = sha(system.toByteArray() + 0 + sha(program).toByteArray() + 0)
    private var generation = 1

    /** A version of a slot from the iPhone: its files by name, put in the folder, and its count on the iPhone's clock. */
    private fun revision(files: Map<String, ByteArray>, count: Int, also: Map<String, Long> = emptyMap(), slot: String): JSONObject {
        for ((name, data) in files) TestDropbox.put("Saves/Console storage/${ConsoleSlots.title(slot)} · ${name.substringAfterLast('/').substringBefore('.')} - Test iPhone - 2026-12-17 10.0$count [${sha(data)}]", data)
        val clock = JSONArray().apply { put(PHONE); put(count); also.forEach { (device, n) -> put(device); put(n) } }
        return JSONObject(mapOf("id" to java.util.UUID.randomUUID().toString().uppercase(), "writer" to PHONE, "deviceName" to "Test iPhone", "clock" to clock,
            "date" to 787_000_000.0 + count, "files" to JSONObject(files.mapValues { blob(it.value) })))
    }

    private fun publish(games: JSONObject, saves: JSONObject) {
        TestDropbox.put("Devices/Test iPhone [$PHONE]/catalog.json", JSONObject(mapOf("format" to 2, "generation" to generation++, "writer" to PHONE,
            "games" to games, "saves" to saves)).toString().toByteArray())
    }

    /** This device's list in the folder, as the iPhone would read it. */
    private fun ownList(): JSONObject? = TestDropbox.names().firstOrNull { it.startsWith("Devices/") && it.endsWith("/catalog.json") && PHONE !in it }
        ?.let { TestDropbox.file(it) }?.let { JSONObject(String(it)) }

    private fun ownSlot(key: String, slot: String): JSONObject? = ownList()?.optJSONObject("saves")?.optJSONObject(key)?.optJSONObject(slot)

    private fun bytes(file: File) = if (file.isFile) file.readBytes() else ByteArray(0)

    suspend fun run(activity: Activity): Int {
        screen = activity
        failures = 0
        val files = KestrelApp.context.filesDir
        val folder = File(files, "selftest-sync").apply { deleteRecursively(); mkdirs() }
        fun game(name: String, system: GameSystem, seed: Int): Game {
            val file = File(folder, name).apply { writeBytes(ByteArray(6000 + seed) { (it * seed + 7).toByte() }) }
            return Library.game(Library.addReceived(file, name, name.substringBeforeLast('.'), system))!!
        }
        val psp = game("Sync Comet.iso", GameSystem.Psp, 3)
        val psp2 = game("Sync Comet Two.iso", GameSystem.Psp, 5)
        val wii = game("Sync Wii.wbfs", GameSystem.Wii, 11)
        val ps2 = game("Sync Card.iso", GameSystem.Ps2, 13)
        val ps2Program = bytes(File(folder, "Sync Card.iso"))
        // A 3DS game with made-up keys, encrypted here as the player's file is and decrypted on the iPhone, and another nobody can read.
        val crypto = com.samgoldsteinm.kestrellab.library.N3dsCrypto
        val n3ds = com.samgoldsteinm.kestrellab.library.N3ds
        val threePlain = File(folder, "plain.3ds")
        val threeKeys = File(folder, "aes_keys.txt")
        val threeFile = File(folder, "Sync Three.3ds")
        val threeOther = game("Sync Three Other.3ds", GameSystem.N3ds, 17)
        withContext(Dispatchers.IO) { crypto.makeTestGame(0, threeFile.path, threePlain.path, null, threeKeys.path, null) }
        val three = Library.game(Library.addReceived(threeFile, threeFile.name, "Sync Three", GameSystem.N3ds))!!
        val keysBefore = n3ds.keysFile.takeIf { it.isFile }?.readBytes()
        val ran = withContext(Dispatchers.IO) { runCatching {
            n3ds.addKeys(threeKeys.readBytes())
            com.samgoldsteinm.kestrellab.emulation.N3dsDecryption.run(three, {}, { false })
        } }
        withContext(Dispatchers.IO) { if (keysBefore != null) n3ds.keysFile.writeBytes(keysBefore) else n3ds.keysFile.delete() }
        val threeProgram = bytes(threePlain)
        check("3DS: the game decrypted here is the file the iPhone has", threeProgram.isNotEmpty() && ran.getOrNull()?.let { bytes(it) }.contentEquals(threeProgram),
            ran.exceptionOrNull())
        fun saves(game: Game) = ConsoleSlots.folder(files, game)
        listOf(psp, psp2, wii, ps2, three, threeOther).forEach { saves(it).deleteRecursively() }

        // Pieces of the format, worked out apart from the app.
        check("console slots: the iPhone's names are understood", ConsoleSlots.isSlot("psp/ULUS10041DATA", ConsoleSlots.KEY) &&
            ConsoleSlots.isSlot("wii/00010000/52534245/data", ConsoleSlots.KEY) && ConsoleSlots.isSlot("wiiu/00050000/10145c00", ConsoleSlots.KEY) &&
            ConsoleSlots.isSlot("game-ps2-card/Mcd001.ps2", "somegame") && !ConsoleSlots.isSlot("psp/../x", ConsoleSlots.KEY) && !ConsoleSlots.isSlot("battery", ConsoleSlots.KEY))
        check("console slots: where they go here", ConsoleSlots.localPath("wiiu/00050000/10145c00", ConsoleSlots.KEY) == "Cemu/save/10145c00" &&
            ConsoleSlots.localPath("wiiu/00050002/10145c00", ConsoleSlots.KEY) == null, ConsoleSlots.localPath("wiiu/00050000/10145c00", ConsoleSlots.KEY))
        check("Dropbox: a path in the app folder is flat, as the iPhone keeps it", Dropbox.stored("Saves/PSP/x.sav") == "/Saves\u2215PSP\u2215x.sav" &&
            Dropbox.path("/Saves\u2215PSP\u2215x.sav") == "Saves/PSP/x.sav")
        check("Dropbox: its header has no letters past ASCII", Dropbox.header("{\"path\":\"/a\u2215b é\"}") == "{\"path\":\"/a\\u2215b \\u00e9\"}", Dropbox.header("\u2215"))

        // The iPhone's console saves are there before this device signs in.
        val paramSfo = ByteArray(1200) { (it * 3).toByte() }
        val data = ByteArray(9000) { (it * 7).toByte() }
        val wiiBanner = ByteArray(3000) { (it * 11).toByte() }
        val card = ByteArray(8192) { (it * 13).toByte() }
        val ps2Key = keyOf("ps2", ps2Program)
        TestDropbox.put("Games/PlayStation 2/Sync Card [${sha(ps2Program)}].iso", ps2Program)
        val games = JSONObject(mapOf(ps2Key to JSONObject(mapOf("title" to "Sync Card", "system" to "ps2", "launch" to "Sync Card.iso",
            "files" to JSONObject(mapOf("Sync Card.iso" to blob(ps2Program))))),
            keyOf("n3ds", threeProgram) to JSONObject(mapOf("title" to "Sync Three", "system" to "n3ds", "launch" to "Sync Three.3ds",
                "files" to JSONObject(mapOf("Sync Three.3ds" to blob(threeProgram)))))))
        TestDropbox.put("Games/Nintendo 3DS/Sync Three [${sha(threeProgram)}].3ds", threeProgram)
        val zeros = "0".repeat(32)
        val threeSlot = "3ds/$zeros/$zeros/title/00040000/00abc100/data"
        val extraSlot = "3ds-extdata/$zeros/$zeros/extdata/00000000/00000abc"
        val threeSave = ByteArray(7000) { (it * 37).toByte() }
        val threeState = ByteArray(4000) { (it * 41).toByte() }
        val extra = ByteArray(2500) { (it * 43).toByte() }
        TestDropbox.put("Devices/Test iPhone [$PHONE]/3ds-extdata.json", JSONObject(mapOf("format" to 2, "generation" to 1, "writer" to PHONE, "games" to JSONObject(),
            "saves" to JSONObject(mapOf(ConsoleSlots.KEY to JSONObject(mapOf(extraSlot to revision(mapOf("user/data" to extra), 1, slot = extraSlot))))))).toString().toByteArray())
        val pspSlot = "psp/ULUS99999DATA"
        val wiiSlot = "wii/00010000/53594e43/data"
        val cardSlot = "game-ps2-card/Mcd001.ps2"
        val phoneWii = revision(mapOf("banner.bin" to wiiBanner), 1, slot = wiiSlot)
        publish(games, JSONObject(mapOf(
            ConsoleSlots.KEY to JSONObject(mapOf(pspSlot to revision(mapOf("PARAM.SFO" to paramSfo, "DATA.BIN" to data), 1, slot = pspSlot), wiiSlot to phoneWii,
                threeSlot to revision(mapOf("00000001/main" to threeSave), 1, slot = threeSlot))),
            keyOf("n3ds", threeProgram) to JSONObject(mapOf("manual-0" to revision(mapOf("state" to threeState), 1, slot = "manual-0"))),
            ps2Key to JSONObject(mapOf(cardSlot to revision(mapOf("save" to card), 1, slot = cardSlot))))))

        // Signing in, as Dropbox's page would send the player back.
        val host = withContext(Dispatchers.IO) { TestDropbox.start() }
        Dropbox.testKey = TestDropbox.KEY
        Dropbox.api = host
        Dropbox.content = host
        Dropbox.site = host
        val page = Dropbox.begin()
        TestDropbox.challenge = page.getQueryParameter("code_challenge")
        check("Dropbox: its page is asked for PKCE and the iPhone's access", page.getQueryParameter("code_challenge_method") == "S256" &&
            page.getQueryParameter("redirect_uri") == "db-${TestDropbox.KEY}://2/token" && page.getQueryParameter("token_access_type") == "offline" &&
            page.getQueryParameter("client_secret") == null, page.getQueryParameter("scope"))
        val back = Uri.parse("db-${TestDropbox.KEY}://2/token?code=${TestDropbox.CODE}&state=${page.getQueryParameter("state")}")
        check("Dropbox: its answer is known", Dropbox.isAnswer(back) && !Dropbox.isAnswer(Uri.parse("db-other://2/token")))
        val wrong = runCatching { withContext(Dispatchers.IO) { Dropbox.finish(Uri.parse("db-${TestDropbox.KEY}://2/token?code=${TestDropbox.CODE}&state=forged")) } }
        check("Dropbox: an answer to another sign-in is refused", wrong.isFailure)
        var savesFirst: Boolean? = null
        Dropbox.begin().also { TestDropbox.challenge = it.getQueryParameter("code_challenge") }.let { again ->
            val token = withContext(Dispatchers.IO) { Dropbox.finish(Uri.parse("db-${TestDropbox.KEY}://2/token?code=${TestDropbox.CODE}&state=${again.getQueryParameter("state")}")) }
            // As with a library that takes long to read through: the first round reads no game, and Stop is pressed at the first one.
            Cloud.firstRead = 0
            Cloud.reading = {
                if (savesFirst == null) {
                    savesFirst = bytes(File(saves(psp), "PSP/SAVEDATA/ULUS99999DATA/DATA.BIN")).contentEquals(data)
                    Cloud.stop()
                }
            }
            Cloud.connectDropbox(token)
        }
        check("sync: console saves come before the games are read through", wait(90) { savesFirst != null } && savesFirst == true, Cloud.problem)
        check("sync: Stop is heard while a game is read", wait(20) { !Cloud.busy } && Cloud.problem?.startsWith("Stopped") == true, Cloud.problem)
        Cloud.sync()
        check("sync: and the next one carries on to the end", wait(60) { !Cloud.busy && Cloud.problem == null }, Cloud.problem)
        Cloud.reading = null
        Cloud.firstRead = 256L shl 20
        check("Dropbox: Cloud Sync goes there", Cloud.place?.kind == "dropbox")
        fun idle() = Cloud.status == null
        check("console saves: the iPhone's PSP save comes to both PSP games", wait(90) {
            bytes(File(saves(psp), "PSP/SAVEDATA/ULUS99999DATA/DATA.BIN")).contentEquals(data) && bytes(File(saves(psp2), "PSP/SAVEDATA/ULUS99999DATA/PARAM.SFO")).contentEquals(paramSfo)
        }, Cloud.problem)
        check("console saves: the Wii's save to its title's folder", wait(30) { bytes(File(saves(wii), "User/Wii/title/00010000/53594e43/data/banner.bin")).contentEquals(wiiBanner) }, Cloud.problem)
        check("console saves: a PS2 game's own card to that game", wait(30) { bytes(File(saves(ps2), "Mcd001.ps2")).contentEquals(card) }, Cloud.problem)
        val sd = "Azahar/sdmc/Nintendo 3DS/$zeros/$zeros"
        val threeHere = File(saves(three), "$sd/title/00040000/00abc100/data/00000001/main")
        check("console saves: the iPhone's 3DS save to the game of its title", wait(30) { bytes(threeHere).contentEquals(threeSave) }, Cloud.problem)
        check("console saves: and to no other 3DS game", !File(saves(threeOther), "$sd/title").exists())
        val extraHere = File(saves(three), "$sd/extdata/00000000/00000abc")
        check("console saves: the iPhone's 3DS extra data", wait(30) { bytes(File(extraHere, "user/data")).contentEquals(extra) && File(extraHere, "boss").isDirectory }, Cloud.problem)
        check("save states: the iPhone's for its decrypted 3DS game, to the encrypted one here",
            wait(30) { bytes(File(files, "States/${three.id}/manual-0.state")).contentEquals(threeState) }, Cloud.problem)
        wait(30) { idle() }
        check("Dropbox: every page read, a busy answer tried again, no header refused",
            TestDropbox.pages.get() > 1 && TestDropbox.busy.get() > 1 && TestDropbox.badHeaders.get() == 0, "${TestDropbox.pages} pages, ${TestDropbox.badHeaders} bad")

        // A save made here goes there, named and listed as the iPhone does.
        val mine = ByteArray(5000) { (it * 17).toByte() }
        File(saves(psp), "PSP/SAVEDATA/NPUH10000SAVE").apply { mkdirs() }.let { File(it, "SAVE.DAT").writeBytes(mine) }
        val threeMine = ByteArray(7000) { (it * 47).toByte() }
        threeHere.apply { parentFile?.mkdirs(); writeBytes(threeMine); setLastModified(System.currentTimeMillis() + 5000) }
        val extraMine = ByteArray(2500) { (it * 53).toByte() }
        File(extraHere, "user/data").apply { parentFile?.mkdirs(); writeBytes(extraMine); setLastModified(System.currentTimeMillis() + 5000) }
        File(extraHere, "mine.txt").writeText("not the archive's")
        TestDropbox.expire()
        Cloud.sync()
        check("console saves: one made here is listed under console-saves", wait(60) {
            ownSlot(ConsoleSlots.KEY, "psp/NPUH10000SAVE")?.optJSONObject("files")?.optJSONObject("SAVE.DAT")?.optString("hash") == sha(mine)
        }, Cloud.problem)
        check("console saves: a 3DS save made here is listed", wait(30) {
            ownSlot(ConsoleSlots.KEY, threeSlot)?.optJSONObject("files")?.optJSONObject("00000001/main")?.optString("hash") == sha(threeMine)
        }, Cloud.problem)
        fun side(): JSONObject? = TestDropbox.names().firstOrNull { it.startsWith("Devices/") && it.endsWith("/3ds-extdata.json") && PHONE !in it }
            ?.let { TestDropbox.file(it) }?.let { JSONObject(String(it)) }
        check("console saves: 3DS extra data goes in a list of its own, as the iPhone reads it", wait(30) {
            val list = side() ?: return@wait false
            val there = list.optJSONObject("saves")?.optJSONObject(ConsoleSlots.KEY)?.optJSONObject(extraSlot)?.optJSONObject("files")
            list.keys().asSequence().toSet() == setOf("format", "generation", "writer", "games", "saves") && list.getLong("generation") > 0 &&
                list.getJSONObject("games").length() == 0 && there?.length() == 1 && there.optJSONObject("user/data")?.optString("hash") == sha(extraMine)
        } && ownList().toString().let { "3ds-extdata" !in it }, side())
        check("console saves: and its file is in the folder, flat", TestDropbox.files.keys.any { sha(mine) in it && it.startsWith("Saves\u2215Console storage\u2215") && '/' !in it },
            TestDropbox.names().filter { sha(mine) in it })
        check("Dropbox: a pass that ran out is renewed", TestDropbox.refused.get() > 0, TestDropbox.refused.get())

        // Played on here from the iPhone's: the new version builds on it, and the iPhone sees that.
        val later = ByteArray(9000) { (it * 19).toByte() }
        File(saves(psp2), "PSP/SAVEDATA/ULUS99999DATA/DATA.BIN").apply { writeBytes(later); setLastModified(System.currentTimeMillis() + 5000) }
        wait(30) { idle() }
        Cloud.sync()
        check("console saves: a newer copy here goes, on top of the iPhone's", wait(60) {
            val slot = ownSlot(ConsoleSlots.KEY, pspSlot) ?: return@wait false
            val clock = slot.getJSONArray("clock")
            slot.getJSONObject("files").optJSONObject("DATA.BIN")?.optString("hash") == sha(later) && (0 until clock.length() step 2).any { clock.getString(it) == PHONE }
        }, Cloud.problem)
        check("console saves: and reaches the other PSP game's copy", wait(30) { bytes(File(saves(psp), "PSP/SAVEDATA/ULUS99999DATA/DATA.BIN")).contentEquals(later) })

        // The Wii's save changed on both devices without a sync between: nothing is chosen for the player.
        wait(30) { idle() }
        val here = ByteArray(3000) { (it * 23).toByte() }
        File(saves(wii), "User/Wii/title/00010000/53594e43/data/banner.bin").apply { writeBytes(here); setLastModified(System.currentTimeMillis() + 5000) }
        val there = ByteArray(3000) { (it * 29).toByte() }
        val phoneNewer = revision(mapOf("banner.bin" to there), 2, slot = wiiSlot)
        publish(games, JSONObject(mapOf(ConsoleSlots.KEY to JSONObject(mapOf(wiiSlot to phoneNewer)),
            ps2Key to JSONObject(mapOf(cardSlot to revision(mapOf("save" to card), 1, slot = cardSlot))))))
        Cloud.sync()
        check("console saves: changed on both, both are offered", wait(60) { Cloud.conflicts.any { it.slot == wiiSlot && it.versions.size == 2 } },
            Cloud.conflicts.map { it.slot } + listOfNotNull(Cloud.problem))
        check("console saves: and the one here stays meanwhile", bytes(File(saves(wii), "User/Wii/title/00010000/53594e43/data/banner.bin")).contentEquals(here))
        App.open(Page.Cloud)
        delay(1500)
        check("the Cloud Sync page shows the Wii save to choose", shown("Wii save · 53594e43"))
        shot("sync-01-cloud-dropbox-conflict")
        Cloud.conflicts.firstOrNull { it.slot == wiiSlot }?.let { conflict -> Cloud.choose(conflict, conflict.versions.first { it.device == "Test iPhone" }) }
        check("console saves: the chosen one is used", wait(60) { Cloud.conflicts.isEmpty() &&
            bytes(File(saves(wii), "User/Wii/title/00010000/53594e43/data/banner.bin")).contentEquals(there) }, Cloud.problem)
        check("console saves: and listed as chosen, on top of both", wait(30) {
            val clock = ownSlot(ConsoleSlots.KEY, wiiSlot)?.getJSONArray("clock") ?: return@wait false
            (0 until clock.length() step 2).count { clock.getString(it) == PHONE && clock.getLong(it + 1) >= 2 } == 1
        })
        wait(30) { idle() }
        shot("sync-02-cloud-dropbox")
        // Upright, as on a phone.
        say("SIZE 1080x2340")
        delay(3000)
        shot("sync-03-cloud-dropbox-upright")
        say("SIZE reset")
        delay(3000)

        // Leaving Dropbox: nothing is deleted, here or there.
        val before = TestDropbox.files.size
        Cloud.disconnect()
        check("Dropbox: disconnecting deletes nothing", Cloud.place == null && TestDropbox.files.size == before && File(saves(psp), "PSP/SAVEDATA/NPUH10000SAVE/SAVE.DAT").isFile)
        delay(1200)
        check("the Cloud Sync page offers Dropbox", shown("Dropbox"))
        shot("sync-04-cloud-places")
        App.back()

        // Games from anywhere in Google Drive, against the Drive stand-in.
        val rom = KestrelApp.context.assets.open("selftest/selftest.gb").use { it.readBytes() }
        val big = ByteArray((9 shl 20) + 33) { (it * 31 + (it shr 13)).toByte() }.also { rom.copyInto(it) }
        Google.passes = { if (it) TestDrive.PASS else "first" }
        Google.host = withContext(Dispatchers.IO) { TestDrive.start() }
        TestDrive.fill(listOf(TestDrive.Game("Faraway Comet", "gb", big, null), TestDrive.Game("Nearby Comet", "gb", rom.copyOf(40_000), null)), emptyMap(), list = false)
        App.open(Page.DriveGames)
        delay(1500)
        check("Games from Google Drive asks for an account first", shown("Choose a Google account"))
        shot("sync-05-drive-games-account")
        DriveGames.connect("player@example.com")
        delay(800)
        press("My Drive")
        check("Games from Google Drive lists a folder", wait(30) { shown("Kestrel Lab Sync") }, DriveGames.question)
        shot("sync-06-drive-games-folder")
        val top = withContext(Dispatchers.IO) { DriveGames.list(DriveGames.MY_DRIVE) }
        val found = withContext(Dispatchers.IO) { DriveGames.scan(top.filter { it.folder }) {} }
        check("Games from Google Drive finds the games in the folders chosen", found.map { it.file.name.substringBefore(" [") }.toSet() == setOf("Faraway Comet", "Nearby Comet"),
            found.map { it.file.name })
        check("and nothing that isn't a game", found.none { it.file.name.endsWith(".json") })
        val far = found.firstOrNull { it.file.name.startsWith("Faraway") }
        val got = far?.let { withContext(Dispatchers.IO) { runCatching { DriveGames.download(it) {} } }.getOrNull() }
        check("Games from Google Drive downloads one whole, carrying on after a break", got != null && got.readBytes().contentEquals(big) && TestDrive.resumed.get() > 0,
            "${TestDrive.cut} cut, ${TestDrive.resumed} carried on")
        App.back()
        DriveGames.disconnect()
        got?.parentFile?.deleteRecursively()
        Google.passes = null
        Google.host = "https://www.googleapis.com"
        TestDrive.stop()

        // Back as it was.
        Dropbox.testKey = null
        Dropbox.api = "https://api.dropboxapi.com"
        Dropbox.content = "https://content.dropboxapi.com"
        Dropbox.site = "https://www.dropbox.com"
        TestDropbox.stop()
        listOf(psp, psp2, wii, ps2, three, threeOther).forEach { Library.remove(it.id); saves(it).deleteRecursively(); File(files, "States/${it.id}").deleteRecursively() }
        folder.deleteRecursively()
        return failures
    }
}
