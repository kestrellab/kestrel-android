package com.samgoldsteinm.kestrellab

import com.samgoldsteinm.kestrellab.emulation.PadClient
import com.samgoldsteinm.kestrellab.emulation.PhonePads
import com.samgoldsteinm.kestrellab.library.ArtKind
import android.net.Uri
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.samgoldsteinm.kestrellab.ui.SettingsPart
import com.samgoldsteinm.kestrellab.sync.Drive
import com.samgoldsteinm.kestrellab.sync.Google
import com.samgoldsteinm.kestrellab.sync.Share
import com.samgoldsteinm.kestrellab.sync.fingerprint
import android.app.Activity
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.util.Log
import com.samgoldsteinm.kestrellab.emulation.GameChoices
import com.samgoldsteinm.kestrellab.emulation.GameLanguage
import com.samgoldsteinm.kestrellab.emulation.GameSettings
import com.samgoldsteinm.kestrellab.emulation.Mappings
import com.samgoldsteinm.kestrellab.emulation.Native
import com.samgoldsteinm.kestrellab.emulation.OnlinePlay
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.PadSource
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.PictureShape
import com.samgoldsteinm.kestrellab.emulation.Room
import com.samgoldsteinm.kestrellab.emulation.RunAhead
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Shortcut
import com.samgoldsteinm.kestrellab.emulation.PictureAdjust
import androidx.compose.ui.semantics.getOrNull
import com.samgoldsteinm.kestrellab.emulation.ScreenEffect
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.SoundLatency
import com.samgoldsteinm.kestrellab.emulation.TouchPicture
import com.samgoldsteinm.kestrellab.library.ArcadeSets
import com.samgoldsteinm.kestrellab.library.Art
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.netplay.GameDescription
import com.samgoldsteinm.kestrellab.netplay.NetPad
import com.samgoldsteinm.kestrellab.netplay.NetplayGame
import com.samgoldsteinm.kestrellab.netplay.NetplayPhase
import com.samgoldsteinm.kestrellab.netplay.NetplaySession
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.library.Manuals
import com.samgoldsteinm.kestrellab.library.SaveBackup
import com.samgoldsteinm.kestrellab.library.SaveImport
import com.samgoldsteinm.kestrellab.library.SaveProblem
import com.samgoldsteinm.kestrellab.library.ScreenScraper
import com.samgoldsteinm.kestrellab.library.SystemFiles
import com.samgoldsteinm.kestrellab.music.Music
import com.samgoldsteinm.kestrellab.ui.ManualPlace
import com.samgoldsteinm.kestrellab.ui.RewindPlace
import com.samgoldsteinm.kestrellab.ui.openManual
import com.samgoldsteinm.kestrellab.ui.DeckStyle
import com.samgoldsteinm.kestrellab.ui.Palette
import com.samgoldsteinm.kestrellab.ui.TileStyle
import com.samgoldsteinm.kestrellab.ui.TouchControls
import com.samgoldsteinm.kestrellab.ui.OverlayLook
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

    private var screen: Activity? = null

    /**
     * A finger across the row of games, let go while it moves: `share` of the screen's width in `steps` frames of 16 ms.
     * The touches carry those times however slowly this machine draws, so a swipe is as fast here as on a real tablet.
     */
    private suspend fun flick(share: Float, steps: Int) {
        val view = screen?.window?.decorView ?: return
        val began = android.os.SystemClock.uptimeMillis()
        val from = if (share < 0) 0.8f else 0.2f
        for (step in 0..steps + 1) {
            val action = when (step) { 0 -> android.view.MotionEvent.ACTION_DOWN; steps + 1 -> android.view.MotionEvent.ACTION_UP; else -> android.view.MotionEvent.ACTION_MOVE }
            val x = view.width * (from + share * minOf(step, steps) / steps)
            val event = android.view.MotionEvent.obtain(began, began + 16L * minOf(step, steps), action, x, view.height * 0.48f, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            if (step < steps) delay(16)
        }
    }

    /** A finger drawn up (or down) the screen, over a share of its height, and lifted once it is still. */
    private suspend fun swipe(share: Float) {
        val view = screen?.window?.decorView ?: return
        val began = android.os.SystemClock.uptimeMillis()
        val from = view.height * if (share > 0) 0.85f else 0.45f
        fun send(action: Int, part: Float) {
            val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, view.width * 0.5f, from - view.height * share * part, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, 0f)
        for (step in 1..20) { delay(16); send(android.view.MotionEvent.ACTION_MOVE, step / 20f) }
        repeat(12) { delay(16); send(android.view.MotionEvent.ACTION_MOVE, 1f) }
        send(android.view.MotionEvent.ACTION_UP, 1f)
        delay(600)
    }

    /** A quick tap at a place given as shares of the screen. */
    private suspend fun touch(x: Float, y: Float) {
        val view = screen?.window?.decorView ?: return
        val began = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, view.width * x, view.height * y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
            delay(50)
        }
        delay(900)
    }

    private suspend fun wait(seconds: Int, until: () -> Boolean): Boolean {
        repeat(seconds * 10) { if (until()) return true; delay(100) }
        return until()
    }

    fun begin(activity: Activity) {
        // Android makes the window again when the system changes under it, as it does while it starts up. Touches go to the newest.
        if (screen != null && screen !== activity) say("the window was made again")
        screen = activity
        // A part that ends a game from its not-responding card goes on in the app's next start (Watchdog.endGame starts it again).
        val next = File(KestrelApp.context.filesDir, NEXT).takeIf { it.isFile }?.let { file -> file.readText().also { file.delete() } }?.lines()
        val what = activity.intent.getStringExtra("selftest") ?: next?.firstOrNull() ?: return
        if (activity.intent.getStringExtra("selftest") == null) failures = next?.getOrNull(1)?.toIntOrNull() ?: 0
        activity.intent.removeExtra("selftest")
        // The test is stopped from outside between its parts, sometimes mid-game: what that leaves is said, not asked about.
        com.samgoldsteinm.kestrellab.emulation.Reports.pending?.let { say("a report was waiting from the last run: ${it.lineSequence().first()}") }
        com.samgoldsteinm.kestrellab.emulation.Reports.dismiss()
        KestrelApp.scope.launch {
            try {
                when (what) { "all" -> everything(); "netplay" -> { recordings(); lobbies(large = false) }; "netplay-large" -> { recordings(large = true); lobbies(large = true) }; "quick-close" -> quickClose(); "match-boots" -> matchBoots(); "match-boots-short" -> matchBoots(short = 1); "match-boots-frame" -> matchBoots(short = 2); "match-boots-state" -> matchBoots(short = 3); "match-boots-classic-cold" -> matchBoots(short = 4); "match-boots-classic-frame" -> matchBoots(short = 5); "match-shaders" -> matchShaders(); "features" -> features(); "computers" -> computers(); "experimental" -> experimentalCores(); "access" -> access(); "touch-editor" -> touchEditor(); "controllers" -> controllers(); "finishing" -> finishing(); "link" -> linkCable(); "features-after" -> featuresAfter(); "power" -> power(); "tv" -> tv(); "tv-cold" -> tvCold(); "skins" -> { library(); failures += SkinTest.run(activity) }; "sync" -> { library(); failures += SyncTest.run(activity) }; else -> upright() }
            } catch (e: Throwable) {
                failures++
                say("FAIL ${Log.getStackTraceString(e).replace('\n', ' ')}")
            }
            say("DONE $failures")
        }
    }

    /** The online test in docs/online-cores.md, with tools/make_test_roms.py --netplay: lines to set beside the iPhone's and
     *  Windows' results. It shows whether the same buttons give the same memory on every device, not that a game stays in step. */
    /** `large`: only Nintendo 64 and GameCube, which the CI's emulator may not have the memory for after the others. */
    private suspend fun recordings(large: Boolean = false) {
        val assets = KestrelApp.context.assets
        fun asset(name: String) = assets.open("netplay/$name").use { it.readBytes() }
        val record = java.nio.ByteBuffer.wrap(asset("recording.kinp")).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        check("the recording is one", record.int == 0x504E494B && record.get() == 1.toByte())
        val players = record.get().toInt()
        val frames = record.int
        val pads = IntArray(frames * players * 5) { if (it % 5 == 0) record.int else record.short.toInt() }
        val root = File(KestrelApp.context.filesDir, "netplay").apply { deleteRecursively() }
        val system = File(root, "system").apply { mkdirs() }
        val saves = File(root, "saves").apply { mkdirs() }
        val content = File(root, "content").apply { mkdirs() }
        // Each console's id, its emulator and its name; Sega CD is played by the Genesis's emulator.
        class Console(val id: String, val core: String, val label: String)
        // The key of a disc of several files, as the other apps make it (worked out apart from the app, from the same rule).
        val tracks = listOf("stir2 (Track 1).bin", "stir2 (Track 2).bin").map { asset("segaCD/$it") }.map { data -> data.size.toLong() to { data.inputStream() as java.io.InputStream } }
        check("a disc of several files has the key the other apps give it", GameDescription.discKey(tracks) ==
            "disc:8f96862db5c189bde32396668534a854f544ae8c4c51a6f15578243ca6c2c8f8:209168", GameDescription.discKey(tracks))
        val consoles = listOf(GameSystem.Atari2600, GameSystem.ColecoVision, GameSystem.Atari5200, GameSystem.Intellivision, GameSystem.NeoGeo, GameSystem.Msx, GameSystem.Ps1, GameSystem.Saturn, GameSystem.N64, GameSystem.GameCube)
            // The large ones in a part of their own ("netplay-large"), on a freshly started app: after the others, the CI's
            // emulator has been seen to hang its graphics on them.
            .filter { large == (it == GameSystem.N64 || it == GameSystem.GameCube) }
            // Each on the core a room plays it on: Nintendo 64's is the rooms' own copy (CoreChoice.room).
            .map { Console(it.id, com.samgoldsteinm.kestrellab.emulation.CoreChoice.room(it), it.label) } + if (large) emptyList() else listOf(Console("segaCD", GameSystem.Genesis.core, "Sega CD"))
        if (large) {
            // Rooms play Nintendo 64 on the rooms' copy and every other console on its usual core; playing alone, the usual one.
            val n64 = com.samgoldsteinm.kestrellab.library.Game("selftest-n64", "Stir", GameSystem.N64, "file:///selftest/stir.z64", fileName = "stir.z64")
            val cores = withContext(Dispatchers.IO) { listOf(true, false).map { com.samgoldsteinm.kestrellab.emulation.CoreChoice.forGame(n64, online = it) } }
            check("an online Nintendo 64 game runs on the rooms' copy of its emulator", cores[0] == "mupen64plus_next_online", cores[0])
            check("a Nintendo 64 game played alone runs on the usual one", cores[1] == "mupen64plus_next", cores[1])
            check("other consoles' rooms use their usual emulator", listOf(GameSystem.Saturn, GameSystem.GameCube, GameSystem.Ps1).all { com.samgoldsteinm.kestrellab.emulation.CoreChoice.room(it) == it.core })
            // The builds the PC and the iPhone match (docs/online-cores.md, section 6).
            val builds = listOf(GameSystem.N64, GameSystem.Saturn, GameSystem.GameCube).map { com.samgoldsteinm.kestrellab.emulation.OnlinePlay.build(it) }
            check("the rooms' builds are the shared ones", builds == listOf("mupen64plus_next_libretro@15bada85+k2:interp",
                "mednafen_saturn_libretro@673f3e5b+k2:interp", "dolphin_libretro@0863ee37+k2:interp"), builds)
        }
        for (console in consoles) {
            // The console's folder: its program, stir.*, and our stand-ins for the files a player would give it.
            val files = assets.list("netplay/${console.id}").orEmpty()
            system.listFiles()?.forEach { it.delete() }
            files.filter { !it.startsWith("stir.") }.forEach { File(system, it).writeBytes(asset("${console.id}/$it")) }
            // A disc is its sheet with its track beside it.
            files.filter { it.startsWith("stir.") }.forEach { File(root, it).writeBytes(asset("${console.id}/$it")) }
            val name = "${console.id}/" + (files.firstOrNull { it == "stir.cue" } ?: files.firstOrNull { it.startsWith("stir.") } ?: continue)
            val program = asset(name)
            val file = File(root, name.substringAfter('/'))
            // A room's clock, as a match sets it, so two starts agree.
            // And an empty card folder, as a match always gives: without one, a new card takes the device's own clock.
            if (console.id == GameSystem.GameCube.id) {
                Native.env("KESTREL_NETPLAY_RTC", "1000000000")
                Native.env("KESTREL_NETPLAY_GCI_A", File(KestrelApp.context.cacheDir, "stir-card").apply { deleteRecursively(); mkdirs() }.path)
            } else {
                Native.env("KESTREL_NETPLAY_RTC", null)
                Native.env("KESTREL_NETPLAY_GCI_A", null)
            }
            val problem = withContext(Dispatchers.IO) {
                // blueMSX reads its machines and C-BIOS from the files that come with the app.
                val from = if (console.id == GameSystem.Msx.id) File(com.samgoldsteinm.kestrellab.emulation.EngineFiles.folder(GameSystem.Msx)!!, "bluemsx") else system
                Native.start("lib${console.core}_libretro.so", program, file.path, from.path, saves.path, "", content.path,
                    arrayOf("kestrel_seed", "1") + when (console.id) {
                        GameSystem.NeoGeo.id -> arrayOf("geolith_system_type", "aes")
                        // Two starts apart: the MSX's clock chip from a fixed day, not this device's (as the PC's test).
                        GameSystem.Msx.id -> arrayOf("bluemsx_msxtype", "Auto", "bluemsx_rtc_source", "fixed epoch")
                        // The interpreter, as every app plays it between devices, and the emulator's own replacement BIOS.
                        GameSystem.Ps1.id -> arrayOf("pcsx_rearmed_drc", "disabled", "pcsx_rearmed_bios", "HLE")
                        // The console's clock from no device's time.
                        GameSystem.Saturn.id -> arrayOf("beetle_saturn_autortc", "disabled")
                        // The interpreter and the options every app plays Nintendo 64 with between devices, and its room's clock.
                        GameSystem.N64.id -> com.samgoldsteinm.kestrellab.emulation.OnlinePlay.roomOptions(GameSystem.N64).flatMap { listOf(it.key, it.value) }.toTypedArray() +
                            arrayOf("kestrel_rtc", "1000000000")
                        GameSystem.GameCube.id -> com.samgoldsteinm.kestrellab.emulation.OnlinePlay.roomOptions(GameSystem.GameCube).flatMap { listOf(it.key, it.value) }.toTypedArray()
                        else -> emptyArray()
                    }, false)
            }
            check("${console.label} starts for the online test", problem == null, problem)
            if (problem != null) continue
            val found = withContext(Dispatchers.Default) { Native.recorded(pads, players) }.orEmpty()
            val core = Native.coreName()
            if (console.id == GameSystem.N64.id) {
                // The room's clock reaches the emulator as the option mupen64plus_next-0003 reads, and the library playing
                // is the rooms' copy (where this process's memory map names the emulators at all).
                val given = Native.options().toList().chunked(2).firstOrNull { it[0] == "kestrel_rtc" }?.getOrNull(1)
                check("the room's clock reaches the Nintendo 64 emulator", given == "1000000000", given)
                val mapped = withContext(Dispatchers.IO) { runCatching { File("/proc/self/maps").readLines() }.getOrDefault(emptyList()) }
                    .map { it.substringAfterLast('/') }.filter { it.startsWith("libmupen64plus_next") }.toSet()
                say("Nintendo 64 room, libraries mapped: ${mapped.ifEmpty { setOf("none named") }}")
                check("Nintendo 64's room plays on the rooms' copy", mapped.isEmpty() || "libmupen64plus_next_online_libretro.so" in mapped, mapped)
            }
            withContext(Dispatchers.IO) { Native.stop() }
            // The SHA-1s of every check, then the first check's state and memory themselves.
            val checks = frames / 120
            check("${console.label} plays the recording through", found.size == checks * 2 + 2, found.size)
            if (found.size != checks * 2 + 2) continue
            // With the state's size: an emulator whose states are laid out differently on another kind of device can't share one.
            say("NET ${console.id} $core:android-arm64 state ${found[checks * 2].size}")
            fun hex(data: ByteArray) = if (data.isEmpty()) "-" else data.joinToString("") { "%02x".format(it) }
            for (i in 0 until checks) say("NET ${console.id} ${(i + 1) * 120} ${hex(found[i * 2])} ${hex(found[i * 2 + 1])}")
            // The first check's state and memory as files, for comparing byte by byte with another app's (tools/selftest.sh takes them).
            KestrelApp.context.getExternalFilesDir("netdump")?.let { dump ->
                File(dump, "${console.id}-00120.state").writeBytes(found[checks * 2]); File(dump, "${console.id}-00120.ram").writeBytes(found[checks * 2 + 1])
            }
        }
    }

    /** GameCube games closed straight after they start, as a guest's game is when the match starts it again, or a player
     *  who leaves while it loads: before its first frame and a second in, with and without a texture pack (dolphin-0016). */
    private suspend fun quickClose() {
        matchAfterEarlyClose()
        val root = File(KestrelApp.context.filesDir, "quick-close").apply { deleteRecursively(); mkdirs() }
        val system = File(root, "system").apply { mkdirs() }
        val content = File(root, "content").apply { mkdirs() }
        val program = KestrelApp.context.assets.open("netplay/gamecube/stir.dol").use { it.readBytes() }
        val file = File(root, "stir.dol").apply { writeBytes(program) }
        // A texture pack of our own for the program (Dolphin names a .dol's game "ID-" and its file's name): tiny pictures.
        fun saves(pack: Boolean) = File(root, if (pack) "saves-pack" else "saves").apply {
            mkdirs()
            if (pack) {
                val folder = File(this, "User/Load/Textures/ID-stir").apply { mkdirs() }
                val picture = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366CC.toInt()) }
                for (i in 0 until 24) File(folder, "tex1_4x4_%016x_14.png".format(0x1234567L * (i + 1))).outputStream().use {
                    picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
        Native.env("KESTREL_NETPLAY_RTC", null)
        Native.env("KESTREL_NETPLAY_GCI_A", null)
        val room = OnlinePlay.roomOptions(GameSystem.GameCube)
        suspend fun once(label: String, pack: Boolean, cache: Boolean, playFor: Long) {
            val options = room + mapOf("dolphin_load_custom_textures" to if (pack) "enabled" else "disabled",
                "dolphin_cache_custom_textures" to if (cache) "enabled" else "disabled")
            val problem = withContext(Dispatchers.IO) {
                Native.start("libdolphin_libretro.so", program, file.path, system.path, saves(pack).path, "", content.path,
                    options.flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
            }
            check("GameCube starts ($label)", problem == null, problem)
            if (problem != null) return
            if (playFor > 0) Native.run(true)
            delay(if (playFor > 0) playFor else 1000)
            val frames = Native.frames()
            say("closing the GameCube game ($label) after $frames frames")
            withContext(Dispatchers.IO) { Native.run(false); Native.stop() }
            check("GameCube closes ($label)", true)
        }
        once("a second in, no pack", pack = false, cache = false, playFor = 1000)
        repeat(3) { once("before its first frame, no pack, ${it + 1}", pack = false, cache = false, playFor = 0) }
        repeat(3) { once("before its first frame, with a pack, ${it + 1}", pack = true, cache = false, playFor = 0) }
        once("before its first frame, a pack read ahead", pack = true, cache = true, playFor = 0)
        repeat(2) { once("a second in, with a pack, ${it + 1}", pack = true, cache = false, playFor = 1000) }
        // And a game started after all that plays.
        val problem = withContext(Dispatchers.IO) {
            Native.start("libdolphin_libretro.so", program, file.path, system.path, saves(true).path, "", content.path,
                (room + mapOf("dolphin_load_custom_textures" to "enabled")).flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
        }
        check("GameCube starts again after being closed early", problem == null, problem)
        if (problem == null) {
            Native.run(true)
            val played = wait(90) { Native.frames() >= 120 }
            check("and plays", played, Native.frames())
            withContext(Dispatchers.IO) { Native.run(false); Native.stop() }
        }
        root.deleteRecursively()
    }

    /**
     * A GameCube guest's match, as in a room: the game opened with the player's own settings and closed before its first
     * frame, then started again for the match. That match boot has to be the same as a cold one (the netplay-large part's
     * "NET gamecube" lines, from a fresh start of the app) and as one after a game that ended normally (an iPhone host's),
     * memory hash for memory hash; and nothing of the first boot may be left behind for the second to trip on (dolphin-0016).
     * First in its part, so that the early close is the first GameCube boot of the process, as on a guest's device.
     */
    private suspend fun matchAfterEarlyClose() {
        val assets = KestrelApp.context.assets
        val record = java.nio.ByteBuffer.wrap(assets.open("netplay/recording.kinp").use { it.readBytes() }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        check("the recording is one", record.int == 0x504E494B && record.get() == 1.toByte())
        val players = record.get().toInt()
        val frames = record.int
        val pads = IntArray(frames * players * 5) { if (it % 5 == 0) record.int else record.short.toInt() }
        val root = File(KestrelApp.context.filesDir, "match-boot").apply { deleteRecursively(); mkdirs() }
        val system = File(root, "system").apply { mkdirs() }
        val saves = File(root, "saves").apply { mkdirs() }
        val content = File(root, "content").apply { mkdirs() }
        val program = assets.open("netplay/gamecube/stir.dol").use { it.readBytes() }
        val file = File(root, "stir.dol").apply { writeBytes(program) }
        // Dolphin's own lines go to the app's log, as in a game: the warnings are looked for there.
        val logging = mapOf("dolphin_log_level" to "4", "dolphin_log_common_enabled" to "enabled", "dolphin_log_boot_enabled" to "enabled",
            "dolphin_log_core_enabled" to "enabled", "dolphin_log_video_enabled" to "enabled")
        val room = OnlinePlay.roomOptions(GameSystem.GameCube) + logging
        com.samgoldsteinm.kestrellab.emulation.AppLog.openCore()
        com.samgoldsteinm.kestrellab.emulation.AppLog.write("game", "starting a GameCube boot closed early, then the match's boot (self-test)")
        // The guest's first start: its own settings, outside a match (no clock, no card folder), closed before a frame.
        Native.env("KESTREL_NETPLAY_RTC", null)
        Native.env("KESTREL_NETPLAY_GCI_A", null)
        val first = withContext(Dispatchers.IO) {
            Native.start("libdolphin_libretro.so", program, file.path, system.path, saves.path, "", content.path,
                (GameSystem.GameCube.options() + logging).flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
        }
        check("GameCube starts with the player's own settings", first == null, first)
        withContext(Dispatchers.IO) { Native.stop() }
        // The match's boot, exactly as the netplay-large part's (recordings): the room's clock, an empty card folder,
        // the room's options and the seed.
        suspend fun match(label: String): List<String>? {
            Native.env("KESTREL_NETPLAY_RTC", "1000000000")
            Native.env("KESTREL_NETPLAY_GCI_A", File(KestrelApp.context.cacheDir, "stir-card").apply { deleteRecursively(); mkdirs() }.path)
            val problem = withContext(Dispatchers.IO) {
                Native.start("libdolphin_libretro.so", program, file.path, system.path, saves.path, "", content.path,
                    (room + mapOf("kestrel_seed" to "1")).flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
            }
            check("GameCube starts for the match", problem == null, problem)
            if (problem != null) return null
            val found = withContext(Dispatchers.Default) { Native.recorded(pads, players) }.orEmpty()
            withContext(Dispatchers.IO) { Native.stop() }
            Native.env("KESTREL_NETPLAY_RTC", null)
            Native.env("KESTREL_NETPLAY_GCI_A", null)
            val checks = frames / 120
            check("GameCube plays the recording through", found.size == checks * 2 + 2, found.size)
            if (found.size != checks * 2 + 2) return null
            // The first check's state and memory, to find where two boots differ (tools/selftest.sh takes them).
            KestrelApp.context.getExternalFilesDir("netdump")?.let { dump ->
                File(dump, "gamecube-$label-00120.state").writeBytes(found[checks * 2]); File(dump, "gamecube-$label-00120.ram").writeBytes(found[checks * 2 + 1])
            }
            return (0 until checks).map { i -> found[i * 2 + 1].joinToString("") { "%02x".format(it) } }
        }
        val afterClose = match("after-close")
        val log = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.AppLog.sinceGameStart() }
        check("the early close was undone", log.contains("the boot was undone"), log.lines().filter { "BOOT" in it }.takeLast(3))
        check("the match's boot registers no event twice", !log.contains("already registered"), log.lines().filter { "already registered" in it }.take(2))
        check("the match's boot finds SYSCONF control given back", !log.contains("s_sysconf_controlled_by_guest"), log.lines().filter { "s_sysconf" in it }.take(2))
        val missing = log.lines().filter { "Missing OGL Extensions" in it }.map { it.substringAfter("Missing OGL Extensions:").trim() }
        check("both boots find the same graphics driver", missing.distinct().size <= 1, missing)
        // For tools/selftest.sh, to set beside the netplay-large part's lines from a fresh start of the app.
        afterClose?.forEachIndexed { i, memory -> say("AFTER-CLOSE gamecube ${(i + 1) * 120} $memory") }
        root.deleteRecursively()
    }

    /** Two GameCube match boots in one start of the app, with the options an iPhone host gives its room (one thread): the
     *  first as a guest's (a cold start), the second as a host's, whose match starts the game again after playing it. A
     *  room compares their memory every 120 frames. */
    private suspend fun matchBoots(short: Int = 0) {
        val assets = KestrelApp.context.assets
        val record = java.nio.ByteBuffer.wrap(assets.open("netplay/recording.kinp").use { it.readBytes() }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        check("the recording is one", record.int == 0x504E494B && record.get() == 1.toByte())
        val players = record.get().toInt()
        val frames = record.int
        val pads = IntArray(frames * players * 5) { if (it % 5 == 0) record.int else record.short.toInt() }
        val root = File(KestrelApp.context.filesDir, "match-boots").apply { deleteRecursively(); mkdirs() }
        val system = File(root, "system").apply { mkdirs() }
        val saves = File(root, "saves").apply { mkdirs() }
        val content = File(root, "content").apply { mkdirs() }
        val program = assets.open("netplay/gamecube/stir.dol").use { it.readBytes() }
        val file = File(root, "stir.dol").apply { writeBytes(program) }
        val room = OnlinePlay.roomOptions(GameSystem.GameCube) + mapOf("dolphin_main_cpu_thread" to "disabled", "kestrel_seed" to "1")
        suspend fun boot(label: String): List<String>? {
            Native.env("KESTREL_NETPLAY_RTC", "1000000000")
            Native.env("KESTREL_NETPLAY_GCI_A", File(KestrelApp.context.cacheDir, "stir-card").apply { deleteRecursively(); mkdirs() }.path)
            val problem = withContext(Dispatchers.IO) {
                Native.start("libdolphin_libretro.so", program, file.path, system.path, saves.path, "", content.path,
                    room.flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
            }
            check("GameCube starts for the match ($label)", problem == null, problem)
            if (problem != null) return null
            val found = withContext(Dispatchers.Default) { Native.recorded(pads, players) }.orEmpty()
            // And the state at the end, to tell a difference made once at the start from one that grows.
            val end = withContext(Dispatchers.Default) { Native.state() }
            KestrelApp.context.getExternalFilesDir("netdump")?.let { dump -> end?.let { File(dump, "gamecube-$label-end.state").writeBytes(it) } }
            withContext(Dispatchers.IO) { Native.stop() }
            Native.env("KESTREL_NETPLAY_RTC", null)
            Native.env("KESTREL_NETPLAY_GCI_A", null)
            val checks = frames / 120
            check("GameCube plays the recording through ($label)", found.size == checks * 2 + 2, found.size)
            if (found.size != checks * 2 + 2) return null
            KestrelApp.context.getExternalFilesDir("netdump")?.let { dump ->
                File(dump, "gamecube-$label-00120.state").writeBytes(found[checks * 2]); File(dump, "gamecube-$label-00120.ram").writeBytes(found[checks * 2 + 1])
            }
            val memory = (0 until checks).map { i -> found[i * 2 + 1].joinToString("") { "%02x".format(it) } }
            memory.forEachIndexed { i, m -> say("BOOT $label ${(i + 1) * 120} $m") }
            return memory
        }
        // 4 and 5: as cold and 2, with the emulator's plain cached interpreter (read once, before its first game).
        if (short >= 4) Native.env("TEXEL_DOLPHIN_INTERP", "classic")
        if (short == 4) {
            boot("classic-cold")
            root.deleteRecursively()
            return
        }
        if (short != 0) {
            // A game that plays one frame, then the match's boot: is it the playing, or how long?
            Native.env("KESTREL_NETPLAY_RTC", "1000000000")
            Native.env("KESTREL_NETPLAY_GCI_A", File(KestrelApp.context.cacheDir, "stir-card").apply { deleteRecursively(); mkdirs() }.path)
            val problem = withContext(Dispatchers.IO) {
                Native.start("libdolphin_libretro.so", program, file.path, system.path, saves.path, "", content.path,
                    room.flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
            }
            check("GameCube starts for one frame", problem == null, problem)
            if (problem == null) {
                // 1: a frame with a state saved and loaded (recorded's middle); 2: a frame alone; 3: a frame, then a state saved.
                if (short == 1) withContext(Dispatchers.Default) { Native.recorded(pads.copyOf(players * 5), players) }
                else withContext(Dispatchers.Default) { Native.runQuietly(); if (short == 3) Native.state() }
                withContext(Dispatchers.IO) { Native.stop() }
            }
            boot(when (short) { 1 -> "after-one-frame"; 2 -> "after-a-frame-alone"; 5 -> "classic-after-a-frame"; else -> "after-a-frame-and-a-state" })
            root.deleteRecursively()
            return
        }
        val cold = boot("cold")
        val again = boot("again")
        val third = boot("third")
        if (cold != null && again != null) {
            val differ = cold.indices.firstOrNull { cold[it] != again[it] }
            check("a match boot after a whole game has the same memory as a cold one (one thread)", differ == null, differ?.let { "first at frame ${(it + 1) * 120}" })
        }
        if (again != null && third != null) {
            val differ = again.indices.firstOrNull { again[it] != third[it] }
            check("two match boots after whole games have the same memory (one thread)", differ == null, differ?.let { "first at frame ${(it + 1) * 120}" })
        }
        root.deleteRecursively()
    }

    /** A GameCube match lent the game's shader caches (MatchShaders), as a room's match boots in a folder of its own: Dolphin
     *  reads them where it was given them, plays the recording with the same memory as the game's own boot, and what the
     *  match wrote comes back. Our program draws through the picture's memory, not the graphics chip, so its caches hold no
     *  pipelines: this shows the lending is harmless and in the right place, not how many shaders a real game is spared. */
    private suspend fun matchShaders() {
        val assets = KestrelApp.context.assets
        val record = java.nio.ByteBuffer.wrap(assets.open("netplay/recording.kinp").use { it.readBytes() }).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        check("the recording is one", record.int == 0x504E494B && record.get() == 1.toByte())
        val players = record.get().toInt()
        val all = record.int
        // The first 360 frames: two boots of the whole recording don't fit in a part's time on the CI's emulator.
        val frames = minOf(all, 360)
        val pads = IntArray(all * players * 5) { if (it % 5 == 0) record.int else record.short.toInt() }.copyOf(frames * players * 5)
        val root = File(KestrelApp.context.filesDir, "match-shaders").apply { deleteRecursively(); mkdirs() }
        val system = File(root, "system").apply { mkdirs() }
        val own = File(root, "game").apply { mkdirs() }
        val match = File(root, "match").apply { mkdirs() }
        val content = File(root, "content").apply { mkdirs() }
        val program = assets.open("netplay/gamecube/stir.dol").use { it.readBytes() }
        val file = File(root, "stir.dol").apply { writeBytes(program) }
        val logging = mapOf("dolphin_log_level" to "4", "dolphin_log_video_enabled" to "enabled")
        val room = OnlinePlay.roomOptions(GameSystem.GameCube) + logging + mapOf("kestrel_seed" to "1")
        com.samgoldsteinm.kestrellab.emulation.AppLog.openCore()
        suspend fun boot(saves: File, label: String): List<String>? {
            com.samgoldsteinm.kestrellab.emulation.AppLog.write("game", "starting a GameCube match boot, $label (self-test)")
            Native.env("KESTREL_NETPLAY_RTC", "1000000000")
            Native.env("KESTREL_NETPLAY_GCI_A", File(KestrelApp.context.cacheDir, "stir-card").apply { deleteRecursively(); mkdirs() }.path)
            val problem = withContext(Dispatchers.IO) {
                Native.start("libdolphin_libretro.so", program, file.path, system.path, saves.path, "", content.path,
                    room.flatMap { listOf(it.key, it.value) }.toTypedArray(), false)
            }
            check("GameCube starts ($label)", problem == null, problem)
            if (problem != null) return null
            val found = withContext(Dispatchers.Default) { Native.recorded(pads, players) }.orEmpty()
            withContext(Dispatchers.IO) { Native.stop() }
            Native.env("KESTREL_NETPLAY_RTC", null)
            Native.env("KESTREL_NETPLAY_GCI_A", null)
            val checks = frames / 120
            check("GameCube plays the recording through ($label)", found.size == checks * 2 + 2, found.size)
            if (found.size != checks * 2 + 2) return null
            return (0 until checks).map { i -> found[i * 2 + 1].joinToString("") { "%02x".format(it) } }
        }
        fun caches(saves: File) = File(saves, "User/Cache").walkTopDown().filter { it.isFile && (it.name.endsWith(".cache") || it.name.endsWith(".uidcache")) }
            .map { "${it.relativeTo(saves).path} ${it.length()}" }.sorted().toList()
        val first = boot(own, "the game's own folder")
        val made = caches(own)
        say("SHADERS own ${made.joinToString()}")
        check("the game's own boot leaves Dolphin's shader caches", made.isNotEmpty(), made)
        val lent = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.MatchShaders.lend(own, match) }
        say("SHADERS $lent")
        check("they are lent to the match's folder whole", caches(match) == made, caches(match))
        val second = boot(match, "the match's folder, lent the caches")
        val log = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.AppLog.sinceGameStart() }
        val read = log.lines().filter { "cached pipelines from" in it || "cached shaders from" in it || "pipeline UIDs" in it || "Discarding" in it }
        read.forEach { say("SHADERS log ${it.trim()}") }
        // The list of pipelines is read on every driver; the compiled ones only where the driver can give them back.
        check("the match's Dolphin reads the lent caches where they were put", read.any { "pipeline UIDs from ${match.path}/User/Cache/" in it }, read)
        check("and keeps it", read.none { "Discarding" in it })
        if (first != null && second != null) {
            val differ = first.indices.firstOrNull { first[it] != second[it] }
            check("a match lent the game's shader caches has the same memory as the game's own boot", differ == null, differ?.let { "first at frame ${(it + 1) * 120}" })
        }
        // What the match compiled goes back; here there is nothing new, and nothing of the game's is lost.
        val back = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.MatchShaders.bringBack(match, own) }
        say("SHADERS $back")
        check("bringing the match's caches back keeps the game's", caches(own).size == made.size, caches(own))
        // A cache that grew in the match comes back, whole.
        val grown = File(match, "User/Cache").listFiles { f: File -> f.name.endsWith(".uidcache") }?.firstOrNull()
        if (grown != null) {
            grown.appendBytes(ByteArray(64))
            withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.MatchShaders.bringBack(match, own) }
            check("a cache that grew in the match comes back", File(own, "User/Cache/${grown.name}").length() == grown.length())
        }
        root.deleteRecursively()
    }

    private suspend fun everything() {
        shot("01-empty")
        TestFolder.fill()
        Library.addFolder(DocumentsContract.buildTreeDocumentUri("${KestrelApp.context.packageName}.test", "root"))
        wait(60) { Library.games.size >= TestFolder.expected && Library.progress == null }
        check("a folder's games are found, with zips and folders inside it", Library.games.size == TestFolder.expected, "${Library.games.size} of ${TestFolder.expected}")
        check("the player's own system files are kept", SystemFiles.has("colecovision.rom") && SystemFiles.has("o2rom.bin"))
        check("a zipped game is found", Library.games.any { it.entry != null })
        // There is no program of our own for these yet, so nothing below says whether they work. The Neo Geo CD's disc is
        // read by the console's own startup program, which only the player has.
        // NAOMI and Atomiswave games need their board's BIOS, which only the player has.
        val untried = setOf(GameSystem.NeoGeo, GameSystem.NeoGeoCd, GameSystem.GameAndWatch, GameSystem.Naomi, GameSystem.Atomiswave)
        check("every console is recognised", Library.systems.toSet() == GameSystem.entries.toSet() - untried, GameSystem.entries.toSet() - untried - Library.systems.toSet())
        check("a text file and a disc track are not taken for games", Library.games.none { it.title == "notes" || it.title == "track" })
        // The games on the device are looked up in the list of known games once, reading each file; after that none is read again.
        check("the games are looked up once", wait(180) { !com.samgoldsteinm.kestrellab.library.Identify.busy && Library.games.none { it.checked == 0 && it.system in com.samgoldsteinm.kestrellab.library.GameIndex.covered && it.entry == null } },
            Library.games.count { it.checked == 0 })
        TestFolder.opened.clear()
        Library.rescan()
        delay(500)
        wait(60) { Library.progress == null }
        check("games already here aren't opened again", TestFolder.opened.none { name -> Library.games.any { it.entry == null && it.fileName == name } }, TestFolder.opened.toList())
        cloud()
        nativeCallbacks()
        val names = listOf(Library.titleOf("Curious George (USA).xiso.iso"), Library.searchName("Flappy Bird v1.1"),
            Library.searchName("Mario Kart World v1.9.0"), Library.searchName("Legend of Kestrel (USA) (Rev 1)"), Library.searchName("Kestrel 2"))
        check("games are looked up without versions or second endings", names == listOf("Curious George", "Flappy Bird", "Mario Kart World", "Legend of Kestrel", "Kestrel 2"), names)
        Library.games.take(9).forEach { Library.markPlayed(it.id); delay(5) }
        val known = Library.games.first { it.title == "Micro Mages" }
        // Covers are looked up as they come into view: the last game played is the first on the screen.
        Library.markPlayed(known.id)
        Art.lookAgain(known)
        check("a cover is found online", wait(25) { Art.file(known.id).exists() })

        for (deck in DeckStyle.entries) {
            Prefs.deck = deck
            delay(4000) // its covers are decoded at their own size, slowly on the emulator
            shot("02-home-${deck.name}")
        }
        // The row as a wheel: a gentle swipe, then a fast one, then back.
        for (deck in DeckStyle.entries) {
            Prefs.deck = deck; delay(2500)
            fun at() = com.samgoldsteinm.kestrellab.ui.HomeState.open?.position?.value ?: -1f
            val start = at()
            flick(-0.15f, 14); shot("02-wheel-${deck.name}-gentle")
            val gentle = at()
            check("${deck.label}: a gentle swipe moves one game", gentle == start + 1, "$start to $gentle")
            flick(-0.5f, 8); shot("02-wheel-${deck.name}-fast")
            val fast = at()
            check("${deck.label}: a fast swipe runs past several", fast >= gentle + 2, "$gentle to $fast")
            // The game it stopped on is the one its details are for: a press on its card opens it, not just picks it.
            if (deck == DeckStyle.Spotlight) {
                touch(0.5f, 0.34f); delay(1500)
                check("after a fast swipe, a press on the card in the middle opens its game", App.pages.lastOrNull() is Page.GameDetails, App.pages.lastOrNull())
                if (App.pages.isNotEmpty()) { App.back(); delay(1500) }
            }
            flick(0.6f, 6); shot("02-wheel-${deck.name}-back")
            check("${deck.label}: and back", at() <= fast - 2, "$fast to ${at()}")
            flick(0.6f, 6); delay(3000); flick(0.6f, 6); delay(3000)
            check("${deck.label}: the row stops at its first game", at() == 0f, at())
        }
        Prefs.deck = DeckStyle.Spotlight; delay(2500)
        touch(0.5f, 0.34f); delay(1500)
        check("a press on the card in the middle opens its game", App.pages.lastOrNull() is Page.GameDetails, App.pages.lastOrNull())
        if (App.pages.isNotEmpty()) App.back()
        for (tiles in TileStyle.entries) {
            Prefs.tiles = tiles
            Prefs.palette = Palette.entries[tiles.ordinal + 1]
            shot("03-tiles-${tiles.name}")
        }
        val large = withContext(Dispatchers.Default) { Art.makeHero(known.id) }
        check("a cover is made large enough for the whole screen", (large?.width ?: 0) >= 1200, "${large?.width} by ${large?.height}")
        Prefs.deck = DeckStyle.Cinema
        Prefs.tiles = TileStyle.Glow
        Prefs.palette = Palette.Sakura
        delay(4000)
        shot("03-cinema-glow")
        swipe(0.6f); shot("03-scrolled-1")
        touch(0.5f, 0.55f); shot("03-chosen")
        swipe(0.28f); shot("03-scrolled-2")
        repeat(3) { swipe(-0.5f) }
        Prefs.deck = DeckStyle.Spotlight
        Prefs.tiles = TileStyle.Plain
        Prefs.palette = Palette.Neon
        Prefs.touchGrid = true
        shot("04-grid")
        Prefs.touchGrid = false
        App.open(Page.HomeDesign); shot("05-home-design"); App.back()
        delay(700) // the page before has to be gone
        for (part in SettingsPart.entries) { Prefs.settingsPart = part; App.open(Page.Settings); shot("06-settings-$part"); App.back() }
        wifi()
        drive()
        App.open(Page.Icons); shot("07-icons"); App.back()
        App.open(Page.SystemFiles); shot("09-system-files"); App.back()
        App.open(Page.Welcome); shot("09-welcome"); App.back()
        App.open(Page.AddingGames); shot("09-adding-games"); App.back()
        archives()
        libraryDepth()
        startupScreens()
        App.quickMenu = true; shot("08-quick-menu"); App.quickMenu = false

        // What an emulator says along the way, kept in the log. The PlayStation 2 last: it is the newest, and a crash there
        // would otherwise hide what follows.
        for (system in GameSystem.entries.sortedBy { it == GameSystem.Ps2 }) {
            if (system == GameSystem.Ps2) Native.env("KESTREL_CORE_LOG_ALL", "1")
            // The CI's emulator is an x86 machine translating ARM code, and its translation stops ARMSX2 at once ("setjmp
            // cookie mismatch", builds 69 to 72), before the emulator says a word. A real ARM device has no translation.
            // Vita3K's memory reads the ARM fault details its own signal handler is given, which a translation doesn't give it.
            if ((system == GameSystem.Ps2 || system == GameSystem.Vita || system == GameSystem.WiiU) && android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true) {
                say("${system.label} was not tried: this emulator translates ARM code, and the translation can't run it"); continue
            }
            if (system == GameSystem.IphoneOs) { say("iPhone OS was not tried: there is no game of our own for it, and touchHLE has its own window"); continue }
            // Played on 64-bit ARM only, and only in builds that have their emulators: the features part checks what they say.
            if (system.experimental) { say("${system.label} was not tried: its emulator runs on 64-bit ARM only, with the player's own keys"); continue }
            if (system == GameSystem.Xbox) { say("Xbox was not tried: its emulator needs Vulkan, which this emulator lacks, and there is no program of our own for it"); continue }
            if (system == GameSystem.PcFx || system in com.samgoldsteinm.kestrellab.library.Computers.systems) { say("${system.label} is tried in the computers part"); continue }
            // An arcade game is found by MAME's name for its set: ours is a program for the Space Invaders board.
            val game = Library.games.firstOrNull { it.system == system && (it.fileName.startsWith("selftest") || system == GameSystem.Arcade && it.fileName == "invaders.zip") }
            if (game == null) say("$system was not tried") else if (system in thorough) play(game) else tryOut(game)
            game?.let { together(it) }
        }
        options(Library.games.first { it.fileName == "selftest.nes" })
        rooms(Library.games.first { it.fileName == "selftest.nes" })
        covers(Library.games.first { it.fileName == "selftest.nes" })
        phones(Library.games.first { it.fileName == "selftest.nes" })
        rewind(Library.games.first { it.fileName == "selftest.nes" })
        manuals(known)
        saves()
        consoleExtras()
        arcade()
        music(Library.games.first { it.fileName == "selftest.nes" })
        val all = Art.All
        all.start()
        check("all missing covers are looked for", wait(60) { all.total > 0 && all.done > 0 }, "${all.done} of ${all.total}, ${all.found} found")
        all.stop()
        check("until that is stopped", wait(10) { !all.running }, all.report)
        val zipped = Library.games.first { it.entry != null }
        Session.play(zipped)
        check("a zipped game starts", wait(20) { Session.stage == Session.Stage.Playing }, Session.problem)
        leave()
        App.open(Page.GameDetails(Library.games.first { it.fileName == "selftest.nes" }.id)); shot("20-game-page"); App.back()
        App.open(Page.GameDetails(known.id)); shot("21-game-page-cover"); App.back()
        App.open(Page.Covers(known.id)); delay(12000); shot("21-artwork-found"); App.back()
        // Last, so that a second core that goes wrong on this emulator can't keep the rest of this part from running.
        secondCores()
    }

    /**
     * Games recognised by what is in their files, collections, the shelf's filters, choosing several games, the system
     * picker and a game's details. Our test program is in no list, so for a while the list is given one line for it.
     */
    /**
     * The consoles' start-up screens: System files lists the optional files, and with a made-up gba_bios.bin (zeros, ours,
     * not a BIOS) a GBA game would be started with the start-up screen, or without it once the switch is off, and never so
     * in a room. Nothing is run with the made-up file: it is gone again before any game starts.
     */
    private suspend fun startupScreens() {
        val fake = File(SystemFiles.folder, "gba_bios.bin")
        if (fake.exists()) { say("startup screens were not tried: a gba_bios.bin is already here"); return }
        val was = com.samgoldsteinm.kestrellab.emulation.StartupScreens.shown(GameSystem.GameBoyAdvance)
        try {
            com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = "gamecube"
            App.open(Page.SystemFiles); delay(2000)
            check("System files lists the GameCube's IPL as optional", shown("IPL.bin") && shown("NTSC, for American and Japanese games") && shown("2 MB"), seen("IPL"))
            shot("81-system-files-gamecube-ipl")
            App.back(); delay(700)
            fake.writeBytes(ByteArray(16 shl 10))
            SystemFiles.arrived()
            com.samgoldsteinm.kestrellab.emulation.StartupScreens.show(GameSystem.GameBoyAdvance, true)
            com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = "advance"
            App.open(Page.SystemFiles); delay(2000)
            check("a console with its file has the start-up switch", shown("gba_bios.bin") && shown("Show the start-up screen") && shown("16 KB"), seen("start-up"))
            shot("82-system-files-start-up-switch")
            App.back(); delay(700)
            fun options(room: Boolean) = com.samgoldsteinm.kestrellab.emulation.StartupScreens.options(GameSystem.GameBoyAdvance, "mgba", room)
            check("with the file and the switch on, mGBA shows the start-up screen", options(false) == mapOf("mgba_use_bios" to "ON", "mgba_skip_bios" to "OFF"), options(false))
            check("never in a room", options(true).isEmpty(), options(true))
            com.samgoldsteinm.kestrellab.emulation.StartupScreens.show(GameSystem.GameBoyAdvance, false)
            check("with the switch off, mGBA skips it", options(false) == mapOf("mgba_skip_bios" to "ON"), options(false))
            fake.delete()
            check("without the file nothing changes", options(false).isEmpty(), options(false))
        } finally {
            fake.delete()
            SystemFiles.arrived()
            com.samgoldsteinm.kestrellab.emulation.StartupScreens.show(GameSystem.GameBoyAdvance, was)
            com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = ""
        }
    }

    /** The same game under another file isn't added twice, unless the player says so. `nes` is recognised as The Kestrel Self Test. */
    private suspend fun sameGames(nes: Game) {
        val add = com.samgoldsteinm.kestrellab.library.AddFiles
        val bytes = withContext(Dispatchers.IO) { Library.read(nes) }
        val other = bytes + ByteArray(16) { 9 }
        val folder = File(KestrelApp.context.filesDir, "selftest-same").apply { deleteRecursively(); mkdirs() }
        fun file(name: String, data: ByteArray) = File(folder, name).apply { writeBytes(data) }
        val files = withContext(Dispatchers.IO) { listOf(file("zz_dump07.nes", bytes), file("Amber Circuit (Europe) (Rev 1).nes", other), file("Amber Circuit (Hack).nes", other), file("Fresh Comet.nes", other)) }
        val review = add.scan(files.map { Uri.fromFile(it) }, null)
        val copies = add.copies(review.games, review.games.associateWith { GameSystem.Nes }).entries.associate { it.key.name to it.value.title }
        check("a renamed copy and another region's are known for games already here, a hack and a new game aren't",
            copies == mapOf("zz_dump07.nes" to "The Kestrel Self Test", "Amber Circuit (Europe) (Rev 1).nes" to "Amber Circuit"), copies)
        check("the list names a game by what is in its file", review.games.firstOrNull { it.name == "zz_dump07.nes" }?.game?.title == "The Kestrel Self Test", review.games.map { it.game?.title })

        add.pending = listOf(Uri.fromFile(files[0]))
        App.open(Page.AddFiles)
        check("the list says it is already in the library, and leaves it out", wait(20) { shown("Already in your library, so left out") } && !shown("Add 1 game"), seen("lready"))
        shot("09-add-files-same")
        check("it can be added anyway", press("The Kestrel Self Test") && wait(5) { shown("Add it anyway") } && press("Add it anyway") && wait(5) { shown("Add 1 game") }, seen("Add"))
        val before = Library.games.size
        check("and then there are two", press("Add 1 game") && wait(15) { Library.games.size == before + 1 }, Library.games.size - before)
        Library.games.firstOrNull { it.fileName == "zz_dump07.nes" }?.let { Library.remove(it.id) }
        App.back(); delay(1000)

        // The same from a folder, where there is no list to look at first.
        val more = File(KestrelApp.context.filesDir, "selftest/More")
        val placed = withContext(Dispatchers.IO) {
            listOf("zz_dump08.nes" to bytes, "Amber Circuit (Europe) (Rev 1).nes" to other, "Amber Circuit (Hack).nes" to other,
                "Amber Circuit (Disc 2).nes" to other).map { (name, data) -> File(more, name).apply { writeBytes(data) } }
        }
        fun there(name: String) = Library.games.any { it.fileName == name }
        Library.rescan()
        check("a folder's hack and second disc are added", wait(30) { there("Amber Circuit (Hack).nes") && there("Amber Circuit (Disc 2).nes") }, Library.games.size)
        check("another region's copy in it isn't, and it is said", !there("Amber Circuit (Europe) (Rev 1).nes") && wait(5) { App.notice?.contains("already in your library") == true }, App.notice)
        check("nor a renamed copy, once it is recognised", wait(40) { !there("zz_dump08.nes") && !com.samgoldsteinm.kestrellab.library.Identify.busy })
        Library.rescan()
        delay(2500)
        wait(30) { Library.progress == null && !com.samgoldsteinm.kestrellab.library.Identify.busy }
        check("and looking again doesn't bring them back", !there("zz_dump08.nes") && !there("Amber Circuit (Europe) (Rev 1).nes") && Library.games.count { it.title == "Amber Circuit" } == 3,
            Library.games.filter { it.title == "Amber Circuit" }.map { it.fileName })
        withContext(Dispatchers.IO) { placed.forEach { it.delete() }; folder.deleteRecursively() }
        Library.games.filter { it.fileName in placed.map { file -> file.name } }.forEach { Library.remove(it.id) }
    }

    private suspend fun libraryDepth() {
        val index = com.samgoldsteinm.kestrellab.library.GameIndex
        val listed = withContext(Dispatchers.IO) { index.list(GameSystem.Snes).size }
        check("the list of games the app recognises came with it", listed > 1000, "$listed Super NES games")
        val nes = Library.games.first { it.fileName == "selftest.nes" }
        val before = nes
        val key = withContext(Dispatchers.IO) {
            val bytes = Library.read(nes)
            index.cartridgeKeys(GameSystem.Nes, bytes.copyOf(minOf(512, bytes.size)), bytes.size.toLong()) { bytes.inputStream() }.first().key
        }
        val real = index.source
        index.source = { system -> if (system == GameSystem.Nes) java.io.StringReader("Kestrel Self Test, The (World)\t1990\tPuzzle\t2\t$key\n") else real(system) }
        index.forget()
        Library.recheck(nes.id)
        check("a game is recognised by its checksum", wait(40) { Library.game(nes.id)?.known == "Kestrel Self Test, The (World)" }, Library.game(nes.id)?.known)
        val seen = Library.game(nes.id)
        check("and takes the list's name, year, genre and players", seen?.title == "The Kestrel Self Test" && seen.year == 1990 && seen.genre == "Puzzle" && seen.players == 2,
            listOf(seen?.title, seen?.year, seen?.genre, seen?.players))
        sameGames(nes)

        val home = com.samgoldsteinm.kestrellab.ui.HomeState.open
        val collections = com.samgoldsteinm.kestrellab.library.Collections
        val other = Library.games.first { it.fileName == "selftest.sms" }
        val made = collections.create("Couch co-op", listOf(nes.id, other.id))
        home?.collection = made
        delay(2500)
        check("a collection shows on the home screen", shown("Couch co-op"), seen("Couch"))
        shot("77-home-collection")
        home?.collection = null
        home?.genre = "Puzzle"
        delay(2000)
        check("the shelf can be narrowed to a genre", shown("The Kestrel Self Test"), seen("Kestrel"))
        shot("77-home-genre")
        home?.clearFilters()
        home?.selecting = true
        home?.selected = setOf(nes.id, other.id)
        delay(1500)
        check("several games can be chosen together", shown("2 selected"), seen("selected"))
        shot("77-home-selecting")
        home?.stopSelecting()

        val dialogs = com.samgoldsteinm.kestrellab.ui.LibraryDialogs
        dialogs.picking = nes.id
        delay(1500)
        check("the system picker opens", shown("Choose a system") && shown("SUGGESTED"), seen("SUGG"))
        shot("78-system-picker")
        dialogs.picking = null; delay(500)
        dialogs.query = "mega drive"
        dialogs.picking = nes.id
        delay(1500)
        check("the picker finds a console by another name", shown("Genesis"), seen("Gen"))
        shot("78-system-picker-search")
        dialogs.picking = null; dialogs.query = ""; delay(500)
        dialogs.details = nes.id
        delay(1500)
        // A dialog is a window of its own, whose words the screen's reader doesn't reach: its picture shows it.
        check("a game's details can be edited", dialogs.details == nes.id && Library.game(nes.id)?.year == 1990, Library.game(nes.id)?.year)
        shot("79-edit-details")
        dialogs.details = null; delay(500)

        Library.update(nes.id) { it.copy(looksLike = GameSystem.Genesis.id) }
        App.open(Page.GameDetails(nes.id)); delay(2500)
        check("the game page shows the list's facts", shown("Released 1990") && shown("Puzzle"), seen("Released"))
        check("and says when a game looks like another console's", shown("This looks like a game for"), seen("looks like"))
        shot("79-game-page-facts")
        App.back(); delay(700)

        // Recently added: a game added now is the first there.
        val newest = File(KestrelApp.context.filesDir, "selftest-added/Newest Kestrel.nes").apply { parentFile?.mkdirs() }
        withContext(Dispatchers.IO) { newest.writeBytes(Library.read(nes)) }
        val added = Library.addReceived(newest, newest.name, "Newest Kestrel", GameSystem.Nes)
        home?.choose(null); home?.recent = true
        delay(2500)
        check("a game just added is first under Recently added", Library.recentlyAdded().firstOrNull()?.id == added && shown("Recently added"),
            Library.recentlyAdded().take(3).map { it.title })
        shot("77-home-recently-added")
        home?.choose(null)
        Library.remove(added)
        newest.parentFile?.deleteRecursively()

        // System files searched: "psx" leaves the PlayStation's section alone.
        com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = "psx"
        App.open(Page.SystemFiles); delay(2000)
        check("System files can be searched by another name", shown("scph5501.bin") && !shown("dc_boot.bin") && !shown("sl31253.bin"), seen("scph"))
        shot("80-system-files-search")
        App.back(); delay(700)
        com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = ""

        made?.let { collections.delete(it) }
        index.source = real
        index.forget()
        Library.update(nes.id) { before.copy(checked = index.VERSION) }
        delay(500)
    }

    /** A stand-in for the iPhone, written from its side of the rules: it finds this device, pairs, sends, and fetches. */
    private suspend fun wifi() {
        Share.addByItself(false)
        Share.turn(true)
        check("sharing starts", wait(10) { runCatching { TestPhone.hello() }.isSuccess })
        val strangers = withContext(Dispatchers.IO) { TestPhone.list().first }
        check("a phone that isn't paired is refused", strangers == 401, strangers)
        Share.newCode()
        App.open(Page.Wifi); shot("22-wifi-pair")
        check("a wrong code is refused", withContext(Dispatchers.IO) { TestPhone.pair("AAAAAAAA") } == 403)
        check("the right one pairs", withContext(Dispatchers.IO) { TestPhone.pair(Share.code!!) } == 200 && Share.phones.size == 1)
        check("a forged request is refused", withContext(Dispatchers.IO) { TestPhone.forged() } == 403)
        check("a name that leaves the folder is refused", withContext(Dispatchers.IO) { TestPhone.put("../../escaped.txt", ByteArray(4)) } == 400)

        // A game of the phone's, with a save.
        val program = KestrelApp.context.assets.open("selftest/selftest.gb").use { it.readBytes() } + ByteArray(512)
        val save = ByteArray(8192) { (it * 7).toByte() }
        withContext(Dispatchers.IO) { TestPhone.publish("Pocket Comet", "gb", "Pocket Comet (World).gb", program, save, 1) }
        check("the phone's game is offered", wait(20) { Share.offers.any { it.title == "Pocket Comet" && it.playable } }, Share.problem)
        App.back(); App.open(Page.Wifi); shot("23-wifi-offers"); App.back()
        Share.receive(Share.offers.filter { it.title == "Pocket Comet" })
        check("and added", wait(20) { Library.games.any { it.title == "Pocket Comet" } }, Share.problem)
        val game = Library.games.firstOrNull { it.title == "Pocket Comet" } ?: return
        val file = File(KestrelApp.context.filesDir, "Saves/${game.id}.sav")
        check("its save comes with it", wait(20) { file.exists() && bytesOf(file).contentEquals(save) }, Share.problem)

        // System files wait to be chosen. What is marked on one console's page stays marked on the next.
        val own = File(SystemFiles.folder, "o2rom.bin").readBytes()
        delay(3000)
        check("no system file comes by itself", !SystemFiles.has("bios.gg") && !SystemFiles.has("pcsx2/bios/ps2.bin"))
        App.open(Page.WifiGet()); shot("26-wifi-consoles")
        for (console in listOf("gameGear", "ps2", "nintendoSwitch")) {
            App.open(Page.WifiGet(console)); delay(500)
            Share.pick(Share.offers.filter { it.system == console }, true)
            if (console == "ps2") shot("27-wifi-console")
            App.back(); delay(500)
        }
        shot("28-wifi-marked"); App.back()
        check("marks last from console to console", Share.picked.size == 4, Share.picked)
        check("a system file already here isn't offered again", Share.offers.any { it.title == "o2rom.bin" && it.here })
        Share.receive(Share.offers.filter { it.key in Share.picked })
        fun same(path: String) = File(SystemFiles.folder, path).let { it.isFile && it.readBytes().contentEquals(TestPhone.systemFiles.getValue(path)) }
        check("marked system files come", wait(20) { Share.picked.isEmpty() && same("bios.gg") }, App.notice)
        check("one for a console it doesn't play too", same("pcsx2/bios/ps2.bin"))
        check("firmware comes whole", same("${TestPhone.FIRMWARE}/a.nca/00") && same("${TestPhone.FIRMWARE}/b.nca/00"))
        check("a game of several files is kept", Share.kept.singleOrNull()?.let { File(Share.received, it.folder).list()?.size == 2 } == true)
        check("and one already here isn't replaced", File(SystemFiles.folder, "o2rom.bin").readBytes().contentEquals(own))
        check("nothing is sent unasked", TestPhone.systemFile("o2rom.bin") == null)
        Share.sendFiles(listOf("o2rom.bin"), true)
        check("a system file chosen here reaches the phone", wait(20) { TestPhone.systemFile("o2rom.bin")?.contentEquals(own) == true }, Share.problem)
        Share.kept.firstOrNull()?.let { game ->
            Share.discard(game.key)
            check("a kept game can be deleted", wait(10) { Share.kept.isEmpty() && !File(Share.received, game.folder).exists() })
        }

        // Played here, then fetched by the phone.
        val later = ByteArray(8192) { (it * 5).toByte() }
        // Saved in the middle of a sync, after it looked at the saves here: the phone's older one must not be put over it.
        val beforeSave = TestPhone.hello().getString("changed")
        Share.beforePlacing = { Share.beforePlacing = null; file.writeBytes(later) }
        Share.sync()
        check("a newer save goes back", wait(20) { TestPhone.savesOf(game.system.id, program).any { it.contentEquals(later) } }, Share.problem)
        check("a save made during a sync is kept", bytesOf(file).contentEquals(later))
        check("an iPhone that asks is told of the new save", wait(10) { TestPhone.hello().getString("changed").let { it != beforeSave && it.length in 1..64 } })
        // Played there without syncing first: both are kept until the player chooses.
        val apart = ByteArray(8192) { (it * 3).toByte() }
        withContext(Dispatchers.IO) { TestPhone.publish("Pocket Comet", "gb", "Pocket Comet (World).gb", program, apart, 2) }
        check("saves changed on both sides are not chosen between", wait(20) { Share.conflicts.size == 1 } && bytesOf(file).contentEquals(later), Share.problem)
        App.open(Page.Wifi); shot("24-wifi-conflict"); App.back()
        Share.conflicts.firstOrNull()?.let { Share.choose(it, it.versions.first { version -> version.device == "Test iPhone" }) }
        check("the chosen save is used", wait(20) { Share.conflicts.isEmpty() && bytesOf(file).contentEquals(apart) }, Share.problem)

        val nes = Library.games.first { it.fileName == "selftest.nes" }
        Share.send(listOf(nes), true)
        check("a game chosen here reaches the phone whole", wait(20) { TestPhone.has(nes.title, Library.read(nes)) }, Share.problem)
        App.open(Page.WifiSend(nes.system.id)); shot("25-wifi-games"); App.back()
        onRequest()
        // Nothing new here: the iPhone's question gets the same answer, and asking it isn't a transfer.
        check("the transfers come to rest", wait(30) { !Share.moving && !Share.busy })
        val calm = TestPhone.hello().getString("changed")
        Share.sync()
        delay(1000)
        check("a sync that changes nothing says so", wait(20) { !Share.busy } && TestPhone.hello().getString("changed") == calm, Share.problem)
        check("asking for changes isn't a transfer", !Share.moving)
        // The phone's newest save is here, and then its list goes: the older one listed here must not come back.
        val newest = ByteArray(8192) { (it * 11).toByte() }
        withContext(Dispatchers.IO) { TestPhone.publish("Pocket Comet", "gb", "Pocket Comet (World).gb", program, newest, 3, after = true) }
        check("a save played on from this one is used at once", wait(20) { bytesOf(file).contentEquals(newest) }, Share.problem)
        delay(1000)
        // Forgotten while a sync runs, and paired again before it ends: the new pairing has seen the old list, so it stays.
        val first = Share.phones.first()
        val again = com.samgoldsteinm.kestrellab.sync.Phone(java.util.UUID.randomUUID().toString().uppercase(), "Paired again", first.key)
        fun lists() = File(KestrelApp.context.getExternalFilesDir(null), "Wi-Fi Sync/Kestrel Lab Sync/Devices").list().orEmpty().count { it.endsWith("[${first.id}]") }
        Share.beforePlacing = { Share.beforePlacing = null; Share.forget(first); Thread.sleep(1000); Share.paired(again) }
        Share.sync()
        check("a phone can be paired again during a sync", wait(20) { Share.phones == listOf(again) }, Share.problem)
        delay(4000)
        check("and the list it has seen stays", lists() == 1)
        Share.paired(first)
        Share.forget(again)
        delay(2000)
        Share.forget(Share.phones.single())
        check("with no phone left the lists go", wait(20) { lists() == 0 })
        delay(6000)
        check("forgetting a phone keeps the newest save", bytesOf(file).contentEquals(newest) && Share.problem == null, Share.problem)
        Library.remove(game.id)
        check("removing a received game deletes the copy", wait(10) { !File(Uri.parse(game.uri).path!!).exists() })
        pcPairing()
        Share.turn(false)
        check("and sharing stops", wait(10) { runCatching { TestPhone.hello() }.isFailure })
    }

    /**
     * Pairing with a PC, by the app's own window and requests. This device's own Wi-Fi sharing answers as the PC does (the same
     * rules), at its address on the network rather than 127.0.0.1, so Android's rules about plain HTTP are met as on a real one.
     */
    private suspend fun pcPairing() {
        val policy = android.security.NetworkSecurityPolicy.getInstance()
        check("plain HTTP is allowed to a PC on the Wi-Fi", policy.isCleartextTrafficPermitted("10.0.0.93"))
        check("and refused to services with a login", listOf("api.screenscraper.fr", "retroachievements.org", "www.googleapis.com", "api.dropboxapi.com").none(policy::isCleartextTrafficPermitted))
        val host = withContext(Dispatchers.IO) { Share.address() }
        check("this device has an address on the network", host != null)
        if (host == null) return
        Share.newCode()
        App.open(Page.Cloud); delay(1500)
        check("the page offers a PC", press("Your PC (Wi-Fi)"))
        suspend fun fill(text: List<String>) {
            val fields = nodes().mapNotNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.SetText)?.action }
            check("its window has an address and a code", fields.size == 2, fields.size)
            fields.zip(text).forEach { (set, words) -> set(androidx.compose.ui.text.AnnotatedString(words)); delay(300) }
        }
        wait(15) { !shown("Looking for PCs") }
        fill(listOf(host, "AAAAAAAA"))
        press("Pair")
        check("a wrong code is said in the window", wait(20) { shown("That code isn't right") } && shown("PC's address"))
        shot("22-pc-pair-wrong")
        fill(listOf("127.0.0.2:1", "AAAAAAAA"))
        press("Pair")
        check("so is an address nothing answers at", wait(40) { shown("That address isn't valid") || shown("couldn't be reached") || shown("isn't reachable") })
        press("Cancel"); App.back()
        // The right code, without the window: that would go on to sync this device with itself.
        val paired = withContext(Dispatchers.IO) { runCatching { com.samgoldsteinm.kestrellab.sync.PcSync.pair(host, Share.code!!, "Itself") } }
        check("the right code pairs", paired.isSuccess && Share.phones.singleOrNull()?.name == "Itself", paired.exceptionOrNull())
        paired.getOrNull()?.let { pc ->
            val names = withContext(Dispatchers.IO) { runCatching { com.samgoldsteinm.kestrellab.sync.PcStore(host, pc.pc, pc.phone, pc.key).names() } }
            check("and its signed list is read", names.isSuccess, names.exceptionOrNull() ?: names.getOrNull()?.size)
        }
        Share.phones.toList().forEach(Share::forget)
        delay(3000)
    }

    /** A phone that says what it has and waits to be asked. */
    private suspend fun onRequest() {
        /** Whether the shared folder holds a copy of its own. */
        fun second(data: ByteArray) = File(KestrelApp.context.getExternalFilesDir(null), "Wi-Fi Sync/Kestrel Lab Sync").walkTopDown()
            .any { fingerprint(data.inputStream()).hash in it.name }
        suspend fun phone(work: () -> Unit) = withContext(Dispatchers.IO) { work() }
        fun saveOf(game: Game) = File(KestrelApp.context.filesDir, "Saves/${game.id}.sav")
        // The sync puts a save in place by replacing the file: read in between, it is not there for a moment.
        val comet = TestPhone.Has("Asked Comet", "gb", "Asked Comet.gb", KestrelApp.context.assets.open("selftest/selftest.gb").use { it.readBytes() } + ByteArray(1024) { 9 })
        val rom = mapOf("asked.bin" to ByteArray(2048) { 8 })
        phone { TestPhone.offer(listOf(comet), rom, sent = false) }
        check("what a phone hasn't sent can be chosen", wait(20) { Share.offers.any { it.title == "Asked Comet" && !it.ready } && Share.older.isEmpty() }, Share.problem)
        check("and isn't in the folder", !TestPhone.stored(comet.program))
        Share.receive(Share.offers.filter { it.title == "Asked Comet" || it.title == "asked.bin" })
        check("the phone is asked for it", wait(20) { TestPhone.asked(comet, "asked.bin", rom.getValue("asked.bin")) }, Share.problem)
        App.open(Page.WifiGet("gb")); shot("29-wifi-waiting"); App.back()

        // Chosen here: sent without being asked for.
        val free = Library.games.filter { it.entry == null && it.id !in Share.sending && !saveOf(it).exists() }
        val mine = free.first { it.system == GameSystem.Genesis }
        val mineThere = TestPhone.Has(mine.title, mine.system.id, mine.fileName, Library.read(mine))
        Share.send(listOf(mine), true)
        check("a game chosen here is sent", wait(20) { TestPhone.lists(mineThere.key) && TestPhone.stored(mineThere.program) }, Share.problem)
        check("as one that was chosen", TestPhone.sends(mineThere.key))
        check("from the player's own file, with no second copy", TestPhone.fetches(mineThere.program) && !second(mineThere.program))
        val o2 = File(SystemFiles.folder, "o2rom.bin").readBytes()
        check("a system file too", TestPhone.systemFile("o2rom.bin")?.contentEquals(o2) == true && !second(o2))

        phone { TestPhone.offer(listOf(comet), rom, sent = true) }
        check("what was asked for is added by itself", wait(30) { Library.games.any { it.title == "Asked Comet" } && File(SystemFiles.folder, "asked.bin").exists() }, App.notice)
        check("with one copy of each", wait(20) { !second(comet.program) && !second(rom.getValue("asked.bin")) } && TestPhone.fetches(comet.program) && TestPhone.fetches(rom.getValue("asked.bin")))
        check("and no longer asked for", wait(20) { Share.wants.isEmpty() && TestPhone.asksNothing() })

        // A game both have, and nobody asked for: only its saves travel.
        val both = free.first { it.system == GameSystem.MasterSystem }
        val shared = TestPhone.Has(both.title, both.system.id, both.fileName, Library.read(both))
        val first = ByteArray(8192) { (it * 13).toByte() }
        Library.addPlayTime(both.id, 90)
        val own = Library.game(both.id)!!.playSeconds
        phone { TestPhone.plays(shared.key, 7200); TestPhone.playsBadly() }
        phone { TestPhone.offer(emptyList(), emptyMap(), sent = true, saves = mapOf(shared to first), turn = 1) }
        check("a save comes without its game being sent", wait(20) { saveOf(both).exists() && bytesOf(saveOf(both)).contentEquals(first) } && !TestPhone.stored(shared.program), Share.problem)
        check("play time adds up", wait(20) { Library.game(both.id)?.let { it.playSeconds == own && it.otherSeconds == 7200L && it.lastPlayedAt != null } == true }, Library.game(both.id)?.totalSeconds)
        check("and only this device's own is told", wait(20) { TestPhone.played(shared.key) == own.toDouble() }, TestPhone.played(shared.key))
        val second = ByteArray(8192) { (it * 17).toByte() }
        saveOf(both).writeBytes(second)
        Share.sync()
        check("and goes back the same way", wait(20) { TestPhone.heldSave(shared.key)?.contentEquals(second) == true }, Share.problem)
        check("with the game still not sent", TestPhone.offers(shared.key) && !TestPhone.lists(shared.key) && !TestPhone.stored(shared.program))
        phone { TestPhone.offer(emptyList(), emptyMap(), sent = true, saves = mapOf(shared to first), turn = 1, late = true) }
        check("saves still on their way are waited for", wait(20) { Share.problem?.contains("haven't arrived") == true } && bytesOf(saveOf(both)).contentEquals(second), Share.problem)
        phone { TestPhone.offer(emptyList(), emptyMap(), sent = true, saves = mapOf(shared to first), turn = 1) }
        check("and then it carries on", wait(20) { Share.problem == null } && bytesOf(saveOf(both)).contentEquals(second), Share.problem)
        phone { TestPhone.offer(emptyList(), emptyMap(), sent = true, wants = listOf(shared.key), saves = mapOf(shared to first), turn = 1) }
        check("a game the phone asks for is sent", wait(20) { TestPhone.lists(shared.key) && TestPhone.fetches(shared.program) }, Share.problem)
        check("and its saves move with it", TestPhone.listedSave(shared.key)?.contentEquals(second) == true && TestPhone.heldSave(shared.key) == null)

        // Chosen on the phone: it goes into the library by itself, and is kept once. Big enough to travel in two pieces.
        val big = TestPhone.Has("Sent Comet", "gb", "Sent Comet.gb", comet.program.copyOf((33 shl 20) + 5))
        Share.addByItself(true)
        phone { TestPhone.offer(listOf(big), emptyMap(), sent = true, sends = listOf(big.key)) }
        check("a game the phone sends is added by itself", wait(60) { Library.games.any { it.title == "Sent Comet" } }, Share.problem)
        check("and is kept once", wait(30) { Share.space() < 20 shl 20 }, Share.space())
        check("while the folder still has all of it", TestPhone.fetches(big.program))
        Library.games.firstOrNull { it.title == "Sent Comet" }?.let { sent ->
            Library.remove(sent.id)
            check("removed here, it goes back to the folder", wait(30) { !File(Uri.parse(sent.uri).path!!).exists() && Share.space() > 33 shl 20 } && TestPhone.fetches(big.program))
        }
        Share.sync(); delay(5000)
        check("and isn't added again", Library.games.none { it.title == "Sent Comet" })
        // Cloud Sync's Restore games removed from this device brings it back, and it can be removed again.
        val restoring = Share.restoreRemoved()
        check("Restore games removed from this device brings it back", restoring >= 1 && wait(60) { Library.games.any { it.title == "Sent Comet" } }, restoring)
        Library.games.firstOrNull { it.title == "Sent Comet" }?.let { again ->
            Library.remove(again.id)
            check("and removed again it stays out", wait(30) { !File(Uri.parse(again.uri).path!!).exists() })
        }

        // An older device joins, and can't ask: what waited is sent, and its saves move to the list.
        val other = free.first { it.system == GameSystem.GameGear }
        val otherThere = TestPhone.Has(other.title, other.system.id, other.fileName, Library.read(other))
        phone { TestPhone.offer(emptyList(), emptyMap(), sent = true, saves = mapOf(otherThere to first), turn = 2) }
        check("a second game's save comes alone", wait(20) { saveOf(other).exists() }, Share.problem)
        saveOf(other).writeBytes(second)
        Share.sync()
        check("and goes back alone", wait(20) { TestPhone.heldSave(otherThere.key)?.contentEquals(second) == true && !TestPhone.stored(otherThere.program) }, Share.problem)
        phone { TestPhone.olderJoins() }
        check("with an older device everything is sent", wait(30) { TestPhone.lists(otherThere.key) && TestPhone.stored(otherThere.program) }, Share.problem)
        check("its saves too", TestPhone.listedSave(otherThere.key)?.contentEquals(second) == true && TestPhone.heldSave(otherThere.key) == null && Share.older == listOf("Older iPhone"), Share.older)
        phone { TestPhone.olderLeaves() }
        // The phone itself is an older one again.
        val plain = TestPhone.Has("Plain Comet", "gb", "Plain Comet.gb", comet.program.copyOf(40_000))
        phone { TestPhone.offer(listOf(plain), emptyMap(), sent = true, older = true) }
        check("and what it sends is added by itself", wait(20) { Library.games.any { it.title == "Plain Comet" } }, Share.problem)
        App.open(Page.Wifi); shot("30-wifi-automatic"); App.back()
        check("a transfer's speed is known once it is over", wait(30) { !Share.moving && Share.lastMoved != null }, Share.lastMoved?.let { "${it.bytes} bytes in ${it.seconds} s, waiting ${it.waiting}, ${it.wifi}" })
        App.open(Page.Wifi); shot("30-wifi-speed"); App.back()
        Share.addByItself(false)
        Library.games.firstOrNull { it.title == "Plain Comet" }?.let { Library.remove(it.id) }
        saveOf(other).delete()
        Share.send(listOf(mine), false)
        Library.games.firstOrNull { it.title == "Asked Comet" }?.let { Library.remove(it.id) }
        saveOf(both).delete()
    }

    /** Games from Google Drive, with a stand-in for the service: passes that run out, a busy answer, pages, pieces, and a connection that breaks off. */
    /**
     * A 7z made here, holding the test NES program under a name of its own: Add files' list shows it with its console, and
     * putting it in place adds it from Games › Unpacked. Taken away again after.
     */
    private suspend fun archives() {
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("a 7z's game: the NES test program is there", false)
        val folder = File(KestrelApp.context.cacheDir, "selftest-archive").apply { deleteRecursively(); mkdirs() }
        val archive = File(folder, "Self Test Archive.7z")
        withContext(Dispatchers.IO) {
            val bytes = Library.read(nes)
            org.apache.commons.compress.archivers.sevenz.SevenZOutputFile(archive).use { out ->
                out.putArchiveEntry(org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry().apply { name = "Self Test Archive/selftest-7z.nes"; size = bytes.size.toLong() })
                out.write(bytes)
                out.closeArchiveEntry()
            }
        }
        com.samgoldsteinm.kestrellab.library.AddFiles.pending = listOf(Uri.fromFile(archive))
        App.open(Page.AddFiles); delay(4000); shot("09-add-files-7z"); App.back()
        delay(1000)
        val review = com.samgoldsteinm.kestrellab.library.AddFiles.scan(listOf(Uri.fromFile(archive)), null)
        val found = review.games.filter { it.game?.system == GameSystem.Nes }
        check("a 7z's game is listed with its console", found.size == 1, review.games.map { it.name } + review.left)
        val said = com.samgoldsteinm.kestrellab.library.AddFiles.commit(review, found.associateWith { it.game!!.system }, emptyMap())
        val added = Library.games.firstOrNull { it.fileName == "selftest-7z.nes" }
        check("it is added from Games, Unpacked", added != null && "/Games/Unpacked/" in added.uri, said)
        added?.let { game ->
            Library.remove(game.id)
            withContext(Dispatchers.IO) { File(Uri.parse(game.uri).path!!).parentFile?.parentFile?.deleteRecursively() }
        }
        folder.deleteRecursively()
    }

    private suspend fun drive() {
        val rom = KestrelApp.context.assets.open("selftest/selftest.gb").use { it.readBytes() }
        val big = ByteArray((33 shl 20) + 77) { (it * 31 + (it shr 13)).toByte() }.also { rom.copyInto(it) }
        val save = ByteArray(8192) { (it * 5).toByte() }
        val mine = Library.games.first { it.system == GameSystem.GameGear && it.entry == null }
        val games = listOf(TestDrive.Game("Drive Comet", "gb", big, save), TestDrive.Game("Small Comet", "gb", rom.copyOf(50_000), null),
            TestDrive.Game(mine.title, mine.system.id, withContext(Dispatchers.IO) { Library.read(mine) }, null))
        val files = mapOf("bios_drive.bin" to ByteArray(2048) { 9 })
        Google.passes = { if (it) TestDrive.PASS else "first" }
        Google.host = withContext(Dispatchers.IO) { TestDrive.start() }
        App.open(Page.Drive); shot("46-drive-connect")
        TestDrive.fill(games, files, list = false)
        Drive.connect("player@example.com")
        check("Drive: an upload without its list is said to be on its way", wait(30) { Drive.status == null && "so far" in Drive.nothing }, Drive.problem ?: Drive.nothing)
        TestDrive.fill(games, files, list = true)
        Drive.run()
        check("Drive: what the iPhone has is offered", wait(30) { Drive.offers.any { it.title == "Drive Comet" && !it.here } }, Drive.problem)
        check("Drive: a run-out pass is renewed, a busy answer tried again, and every page read",
            TestDrive.refused.get() > 0 && TestDrive.busy.get() > 1 && TestDrive.pages.get() > 3, "${TestDrive.refused} refused, ${TestDrive.pages} pages")
        check("Drive: a game already here isn't offered again", Drive.offers.any { it.title == mine.title && it.here }, Drive.offers.map { "${it.title} ${it.here}" })
        wait(20) { Drive.status == null }
        shot("46-drive-connected")
        App.open(Page.WifiGet(drive = true)); shot("47-drive-consoles")
        App.open(Page.WifiGet("gb", true)); shot("47-drive-games"); App.back(); App.back(); App.back()
        Drive.receive(Drive.offers.filter { it.title == "Drive Comet" || it.title == "bios_drive.bin" })
        check("Drive: a game in two pieces is added", wait(90) { Library.games.any { it.title == "Drive Comet" } }, Drive.problem)
        val added = Library.games.firstOrNull { it.title == "Drive Comet" }
        val whole = added != null && withContext(Dispatchers.IO) { Library.read(added).contentEquals(big) }
        check("Drive: whole, after the connection broke off", whole && TestDrive.resumed.get() > 0, "${TestDrive.cut} cut, ${TestDrive.resumed} carried on")
        val file = added?.let { File(KestrelApp.context.filesDir, "Saves/${it.id}.sav") }
        check("Drive: its save comes with it", wait(20) { file?.isFile == true && bytesOf(file).contentEquals(save) }, Drive.problem)
        check("Drive: a system file comes too", wait(20) { Drive.status == null && File(SystemFiles.folder, "bios_drive.bin").length() == 2048L }, Drive.problem)
        check("Drive: what wasn't chosen stays there", Library.games.none { it.title == "Small Comet" })
        check("Drive: nothing is left over", File(com.samgoldsteinm.kestrellab.library.Storage.primary, "Drive").list().isNullOrEmpty())
        val own = ByteArray(8192) { 1 }
        file?.writeBytes(own)
        Drive.run()
        wait(20) { Drive.status == null }
        check("Drive: a save played on here is never replaced", file?.let(::bytesOf)?.contentEquals(own) == true, Drive.problem)
        Drive.disconnect()
        check("Drive: disconnecting keeps the game", Drive.account == null && Library.games.any { it.title == "Drive Comet" })
        added?.let { Library.remove(it.id) }
        file?.delete()
        File(SystemFiles.folder, "bios_drive.bin").delete()
        Google.passes = null
        Google.host = "https://www.googleapis.com"
        TestDrive.stop()
    }

    /** A game's own settings, seen and felt: effects, shapes, held buttons, a mapping, run-ahead. */
    private suspend fun options(game: Game) {
        // RetroAchievements asked for while signed out: rcheevos says no, and the game plays on.
        com.samgoldsteinm.kestrellab.emulation.Native.raGame(com.samgoldsteinm.kestrellab.emulation.Achievements.console(game.system))
        Session.play(game, fresh = true)
        if (!wait(20) { Session.stage == Session.Stage.Playing }) return check("a game starts for its settings", false, Session.problem)
        delay(1000)
        check("a game plays with achievements asked for, signed out", Session.stage == Session.Stage.Playing && Native.rate() > 0)
        delay(1500)
        for (effect in ScreenEffect.choices(game.system).drop(1)) {
            GameSettings.change(game) { copy(effect = effect) }
            shot("14-effect-${effect.name}")
        }
        check("its screen effects draw", Native.shaderProblems() == 0, "${Native.shaderProblems()} refused")
        GameSettings.change(game) { copy(effect = null, shape = PictureShape.Wide) }; shot("15-shape-wide")
        GameSettings.change(game) { copy(shape = PictureShape.Original, touchPicture = TouchPicture.Fill) }; shot("15-picture-fill")
        GameSettings.change(game) { copy(touchPicture = null, hold = Pad.SELECT) }
        Pads.touch(Pad.SELECT); Pads.touch(0)
        check("a held button stays pressed after a tap", Pads.latched == Pad.SELECT)
        Pads.touch(Pad.SELECT); Pads.touch(0)
        check("and another tap lets it go", Pads.latched == 0)
        val mapping = Mappings.add(game.system).let { it.copy(jobs = mapOf(PadSource.North to Pad.START, PadSource.East to 0)) }
        Mappings.update(mapping)
        check("a controller button does its new job", Pads.meaning(Pad.X) == Pad.START && Pads.meaning(Pad.A) == 0 && Pads.meaning(Pad.B) == Pad.B)
        App.open(Page.Mapping(game.system.id, mapping.id))
        Mappings.delete(mapping)
        App.back()
        check("and its own again without the mapping", Pads.meaning(Pad.X) == Pad.X)
        GameSettings.change(game) { copy(hold = 0, latency = SoundLatency.VeryHigh, runAhead = RunAhead.One) }
        val before = Native.frames()
        delay(6000)
        check("a game runs on with run-ahead and a longer sound delay", Native.frames() > before + 30 && blue(middle()), "#%06X, %d frames".format(middle(), Native.frames() - before))
        Prefs.showClock = true; Prefs.showRate = true
        shot("16-clock-and-rate")
        Prefs.showClock = false; Prefs.showRate = false
        GameSettings.change(game) { GameChoices(shape = PictureShape.Wide, language = GameLanguage.French, hold = 3) }
        check("a game's settings are kept as they are", GameChoices.read(org.json.JSONObject(GameSettings[game].write().toString())) == GameSettings[game])
        GameSettings.change(game) { GameChoices() }
        leave()
        App.open(Page.GameSettings(game.id)); shot("17-game-settings"); App.back()
        App.open(Page.Mapping()); shot("18-mapping"); App.back()
    }

    private suspend fun play(game: Game) {
        val name = game.system.label
        Session.play(game, fresh = true)
        if (!wait(20) { Session.stage != Session.Stage.Loading }) return check("$name starts", false, "still loading")
        check("$name starts", Session.stage == Session.Stage.Playing, if (Session.stage == Session.Stage.Failed) Session.problem else Native.coreName())
        if (Session.stage != Session.Stage.Playing) return leave()
        delay(1500)
        suspend fun speed(time: Long): Double {
            val from = Native.frames()
            val began = System.nanoTime()
            delay(time)
            return (Native.frames() - from) / ((System.nanoTime() - began) / 1e9)
        }
        var rate = speed(3000)
        // After this machine stalls, a game catches up for a moment. One that really runs too fast still does over 12 seconds.
        if (rate > 63) { say("$name at first: %.1f frames a second".format(rate)); rate = speed(12000) }
        // The emulator translates every ARM instruction, which halves the two most exact cores. Too fast is always wrong.
        // Some of the machines are much slower than others.
        val least = when (game.system) { GameSystem.Nes, GameSystem.Snes -> 10.0; GameSystem.Genesis -> 25.0; else -> 45.0 }
        check("$name keeps its speed", rate in least..63.0, "%.1f frames a second".format(rate))
        exact(game)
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

    /** The consoles played from start to finish in `play`; the rest are tried more briefly. */
    private val thorough = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.Genesis, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance)

    /** Programs of ours that turn the screen blue. The others only loop: they show that the console starts and runs. */
    private val turnsBlue = setOf(GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.Sg1000, GameSystem.PcEngine, GameSystem.SuperGrafx,
        GameSystem.Atari2600, GameSystem.ColecoVision, GameSystem.Pico8, GameSystem.Tic80, GameSystem.Wasm4, GameSystem.Ds, GameSystem.Ps1,
        GameSystem.N64, GameSystem.Saturn, GameSystem.Dreamcast, GameSystem.Psp, GameSystem.GameCube, GameSystem.Wii, GameSystem.N3ds, GameSystem.Ps2)

    private val heavy = setOf(GameSystem.Ps1, GameSystem.N64, GameSystem.Saturn, GameSystem.Dreamcast, GameSystem.Psp, GameSystem.GameCube, GameSystem.Wii, GameSystem.N3ds, GameSystem.Ps2)

    private suspend fun tryOut(game: Game) {
        val name = game.system.label
        Session.play(game, fresh = true)
        // A 3DS game is looked at first (is it encrypted?): until it is this one's turn, the stage is still the last game's.
        wait(20) { App.playing?.id == game.id }
        wait(20) { Session.stage != Session.Stage.Loading }
        check("$name starts", Session.stage == Session.Stage.Playing, if (Session.stage == Session.Stage.Failed) Session.problem else Native.coreName())
        if (Session.stage != Session.Stage.Playing) return leave()
        // Without a graphics chip, and translated, its first pictures take many seconds each here: how fast it is says nothing.
        val slow = game.system == GameSystem.N3ds || game.system == GameSystem.Ps2
        if (slow) check("$name goes on", wait(90) { Native.frames() > 10 }, "${Native.frames()} frames")
        // It starts beside the app, which shows nothing until then.
        if (game.system == GameSystem.Ps2) wait(90) { blue(middle()) }
        delay(2500)
        val from = Native.frames()
        val began = System.nanoTime()
        // Long enough that catching up after one hiccup isn't taken for running fast.
        delay(5000)
        val rate = (Native.frames() - from) / ((System.nanoTime() - began) / 1e9)
        check("$name runs, no faster than it should", rate > (if (slow) 0 else 4) && rate < Native.rate() * 1.06, "%.1f of %.1f frames a second".format(rate, Native.rate()))
        exact(game)
        val colour = middle()
        if (game.system in turnsBlue || game.system in computersBlue) check("$name shows its blue", blue(colour), "#%06X".format(colour)) else say("$name shows #%06X".format(colour))
        say("SHOT 12-play-${game.system.id}")
        delay(2500)
        if (game.system == GameSystem.GameBoy) {
            // The handheld effects, on the console they were made for.
            for (effect in listOf(ScreenEffect.GameBoyGreen, ScreenEffect.SoftLcd)) {
                GameSettings.change(game) { copy(effect = effect) }
                delay(800)
                say("SHOT 14-effect-${effect.name}")
                delay(1200)
            }
            GameSettings.change(game) { copy(effect = null) }
            check("the Game Boy's own screen effects draw", Native.shaderProblems() == 0, "${Native.shaderProblems()} refused")
        }
        if (game.system in heavy) {
            say("$name has ${(Native.moments()?.size ?: 2) - 2} moments to go back to, reason ${Native.moments()?.firstOrNull()}")
            if (ScreenEffect.supports(game.system)) {
                GameSettings.change(game) { copy(effect = ScreenEffect.Crt) }
                delay(500)
                say("SHOT 12-play-${game.system.id}-crt")
                delay(2500)
                GameSettings.change(game) { copy(effect = null) }
            }
        }
        if (game.system.states) {
            Session.save()
            val saved = wait(if (slow) 60 else 8) { SaveStates.list(game.id).any { !it.automatic } }
            check("$name saves its state", saved)
            App.notice = null
            if (saved) {
                Session.pause()
                Session.load(SaveStates.list(game.id).first { !it.automatic })
                check("$name loads its state", wait(if (slow) 60 else 5) { !Session.paused }, App.notice)
            }
        }
        leave()
        if (game.system == GameSystem.Ps2) again(game)
    }

    /** The computers' programs of ours that turn the screen blue (tools/make_test_roms.py). */
    private val computersBlue = setOf(GameSystem.Dos, GameSystem.ZxSpectrum, GameSystem.AmstradCpc)

    /**
     * The home computers and the PC-FX ("computers"): each is found, by its ending or, for the endings several share, by
     * what the file says of itself. Those with their ROMs in their emulator play our programs; the others say which of
     * the player's files they need. Then a computer's keyboard, upright and sideways.
     */
    private suspend fun computers() {
        library()
        // A fresh install's window can be made again in its first seconds; the first game waits for that to pass.
        delay(8000)
        val systems = GameSystem.entries.filter { it == GameSystem.PcFx || it in com.samgoldsteinm.kestrellab.library.Computers.systems }
        for (system in systems) {
            val game = Library.games.firstOrNull { it.system == system && it.fileName.startsWith("selftest") }
            check("${system.label}: our test file is found as one of its games", game != null, Library.games.filter { it.fileName.startsWith("selftest") }
                .filter { it.system in systems }.joinToString { "${it.fileName}=${it.system.id}" })
            game ?: continue
            if (SystemFiles.missing(game) == null) {
                tryOut(game)
                continue
            }
            App.notice = null
            Session.play(game, fresh = true)
            wait(20) { Session.stage != Session.Stage.Loading }
            val first = SystemFiles.all.first { it.system == system && it.needed }.name.substringAfterLast('/')
            check("${system.label}: Play says which of the player's files it needs", Session.stage == Session.Stage.Failed &&
                Session.problem?.contains(first) == true && Session.problem?.contains("System files") == true, "${Session.stage}: ${Session.problem}")
            shot("95-needs-${system.id}")
            leave()
        }
        // Each that plays starts a second time, as a player's next game does: its emulator stays loaded, and starts again.
        val played = Library.games.filter { it.system.computer && it.system != GameSystem.Msx && it.fileName.startsWith("selftest") &&
            it.system in systems && SystemFiles.missing(it) == null }
        for (game in played) {
            if (game.system in Session.oncePerRun) {
                // An emulator that starts one game in each run of the app: a second asks to restart it first.
                Session.play(game, fresh = true)
                delay(1500)
                check("a second ${game.system.label} game asks to restart the app first", App.restartFor == game && App.playing == null,
                    "${App.playing?.title}, ${App.restartFor?.title}")
                shot("96-restart-${game.system.id}")
                App.restartFor = null
                continue
            }
            Session.play(game, fresh = true)
            check("${game.system.label} starts a second time", wait(30) { Session.stage == Session.Stage.Playing }, "${Session.stage}: ${Session.problem}")
            delay(2000)
            leave()
            // Memory it spoiled would show here, by the game that spoiled it, rather than in the next.
            Runtime.getRuntime().gc(); delay(1500)
        }
        // Played without its ROMs in a test, the C64 would only be guessed at: the message names all three.
        check("the C64 names its three ROMs", SystemFiles.missing(GameSystem.C64)?.let { it.contains("kernal-901227-03.bin") && it.contains("basic-901226-01.bin") &&
            it.contains("chargen-901225-01.bin") } == true, SystemFiles.missing(GameSystem.C64))
        // A computer's keyboard, on the first that plays our program: over the game, upright and sideways.
        val keyed = played.firstOrNull { it.system !in Session.oncePerRun } ?: return
        Session.play(keyed, fresh = true)
        if (!wait(20) { Session.stage == Session.Stage.Playing }) return check("${keyed.system.label} starts for its keyboard", false, Session.problem)
        com.samgoldsteinm.kestrellab.ui.ComputerKeyboard.toggle()
        delay(1200)
        check("the keyboard opens over a computer's game", com.samgoldsteinm.kestrellab.ui.ComputerKeyboard.open)
        shot("96-computer-keyboard")
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE; delay(2500)
        shot("96-computer-keyboard-sideways")
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; delay(1500)
        com.samgoldsteinm.kestrellab.ui.ComputerKeyboard.close()
        leave()
    }

    /** The PlayStation 2 a second time: it goes on from where it was left while it is still starting, at twice the size. */
    private suspend fun again(game: Game) {
        val name = game.system.label
        check("$name's BIOS was found beside the games", SystemFiles.missing(game.system) == null && SystemFiles.has("${SystemFiles.PS2}/our-own-ps2.bin"))
        val state = SaveStates.automatic(game.id)
        check("$name keeps its place", state != null, state?.file?.length())
        check("$name's states are no bigger than they need to be", state != null && state.file.length() < 40_000_000, state?.file?.length())
        App.notice = null
        GameSettings.change(game) { copy(resolution = "2x") }
        Session.play(game)
        check("$name continues there", wait(60) { Session.stage == Session.Stage.Playing } && App.notice?.contains("couldn't") != true, App.notice)
        check("$name shows its blue there", wait(60) { blue(middle()) }, "#%06X".format(middle()))
        val size = Native.picture()
        check("$name draws at the resolution chosen", size != null && size[0] >= 1200, "${size?.get(0)}x${size?.get(1)}")
        GameSettings.change(game) { copy(resolution = null) }
        leave()
    }

    /** Run-ahead may only be offered where going back a moment and playing on gives exactly the same game. */
    private suspend fun exact(game: Game) {
        if (game.system !in RunAhead.systems) return
        val same = withContext(Dispatchers.Default) { Native.exact(30) }
        check("${game.system.label} goes back exactly, for run-ahead", same == 1, same)
    }

    /**
     * A room without a network. It holds the game back, then plays the same two seconds twice from one state: first as
     * the host, who loads its own state, then as a joiner, who comes from somewhere else in the game.
     */
    private class Alone : Room {
        @Volatile var open = false
        @Volatile var frame = 0
        @Volatile var host = ""
        @Volatile var joiner = ""
        @Volatile var steady = ""
        private var start: ByteArray? = null
        private var ends: ByteArray? = null
        private var halfway: ByteArray? = null
        /** Where the joiner's state is not the host's: straight after taking it, halfway and at the end. */
        @Volatile var apart = ""

        private fun compare(what: String, one: ByteArray?, other: ByteArray?) {
            if (one == null || other == null || one.size != other.size) { apart += " $what: ${one?.size} and ${other?.size} bytes;"; return }
            val at = one.indices.filter { one[it] != other[it] }
            if (at.isNotEmpty()) apart += " $what: ${at.size} of ${one.size} bytes, " + at.take(12).joinToString(" ") { "$it:%02x/%02x".format(one[it], other[it]) } + " … ${at.last()};"
        }

        private fun print() = Native.state()?.let { state -> java.security.MessageDigest.getInstance("SHA-1").digest(state).take(8).joinToString("") { "%02x".format(it) } } ?: "none"

        override fun before(): Int {
            if (!open) return 0
            when (frame) {
                30 -> { start = Native.state(); start?.let(Native::takeState); compare("taken", start, Native.state()) }
                90 -> { steady = print(); halfway = Native.state() }
                150 -> { host = print(); ends = Native.state() }
                180 -> start?.let { Native.takeState(it); Native.runQuietly(); Native.takeState(it); compare("joined", it, Native.state()) }
                240 -> { steady += " " + print(); compare("halfway", halfway, Native.state()) }
                300 -> { compare("end", ends, Native.state()); joiner = print() }
            }
            return if (frame % 50 == 7) 2 else 1
        }

        override fun pads(into: IntArray) {
            into.fill(0)
            // The same buttons in both runs, for two players, and other ones between them.
            val step = if (frame in 180..299) frame - 150 else frame
            if (step in 30..149) { into[0] = 1 shl (step / 8 % 12); into[5] = 1 shl (step / 5 % 12) } else if (step >= 150) into[0] = Pad.RIGHT
        }

        override fun after() { frame++ }
    }

    /** The host's half of online play, as far as one device can show it. */
    private suspend fun together(game: Game) {
        if (game.system !in OnlinePlay.systems) return
        val name = game.system.label
        val room = Alone()
        var told = emptyMap<String, String>()
        var left = false
        Session.play(game, fresh = true, online = Session.Online(room, true, emptyMap(), { options, _ -> told = options }, {}, { left = true }))
        if (!wait(20) { Session.stage == Session.Stage.Playing }) return check("$name starts in a room", false, Session.problem)
        delay(700)
        val held = Native.frames()
        check("$name waits for the others", held == 0L, held)
        room.open = true
        val done = wait(60) { room.joiner.isNotEmpty() }
        check("$name plays in a room", done, "${room.frame} frames, ${told.size} options")
        say("$name in step: ${room.host == room.joiner} (${room.host} ${room.joiner}; halfway ${room.steady})")
        if (room.apart.isNotEmpty()) say("$name in step, apart:${room.apart}")
        Session.pause()
        val from = room.frame
        check("$name plays on behind the menu", wait(5) { room.frame > from + 10 })
        Session.endOnline()
        check("$name stops there when the room ends", left && Session.online == null)
        Session.resume()
        val alone = Native.frames()
        check("$name plays on alone", wait(5) { Native.frames() > alone + 10 })
        leave()
    }

    /** A friend without a game: it takes the app's state, or gives one it was given, and presses A when told to. */
    private class Friend(private val session: NetplaySession, private var kept: ByteArray?) : NetplayGame {
        @Volatile var frames = 0
        @Volatile var pressing = false
        @Volatile var seen = 0
        @Volatile private var going = true
        val state get() = kept
        private val runner = kotlin.concurrent.thread(name = "friend") {
            while (going) {
                val go = session.before(this)
                if (go == 0) { Thread.sleep(2); continue }
                session.pads().forEachIndexed { port, pad -> if (pad != null && pad.buttons != 0) seen = seen or (1 shl port) }
                session.after()
                frames++
                Thread.sleep(15)
            }
        }
        fun stop() { going = false; session.leave(); runner.join(2000) }
        override fun state() = kept
        override fun load(state: ByteArray): Boolean { kept = state; return true }
        override fun runQuietly() {}
        override fun pad() = NetPad(if (pressing) Pad.A else 0, 0, 0, 0, 0)
        /** A large console's match: started again at once, from nothing. */
        @Volatile var restarts = 0
        override fun restart(files: Map<String, ByteArray>, clock: Long, done: () -> Unit): Boolean { restarts++; done(); return true }
    }

    /** Both ends of a room, through the real lobby: the app hosts and a friend joins, then the other way round. */
    private suspend fun rooms(game: Game) {
        App.open(Page.Online(game.id)); shot("19-online")
        OnlinePlay.host(game)
        if (!wait(30) { OnlinePlay.status?.phase == NetplayPhase.WAITING && Session.stage == Session.Stage.Playing }) {
            check("a room opens", false, OnlinePlay.problem ?: OnlinePlay.status?.phase)
            OnlinePlay.leave(); if (App.playing != null) leave(); App.back()
            return
        }
        check("a room opens", OnlinePlay.status?.code?.length == 6)
        check("the room opens with its lobby", wait(10) { com.samgoldsteinm.kestrellab.ui.lobbyShowing(OnlinePlay.status) }, OnlinePlay.status?.lobby)
        shot("19-online-waiting")
        Session.pause(); shot("19-online-menu"); Session.resume()
        val hosted = OnlinePlay.status!!.game!!
        val first = NetplaySession.join(OnlinePlay.status!!.code!!, "A friend")
        check("a friend finds the room and its game", wait(20) { first.status.value.phase == NetplayPhase.FOUND } && first.status.value.game?.sameGame(hosted) == true, first.status.value.phase)
        first.accept(listOfNotNull(hosted.build))
        val friend = Friend(first, null)
        check("the friend is ready in the lobby", wait(30) { OnlinePlay.status?.lobby?.seats?.any { !it.you && it.status == "ready" } == true }, OnlinePlay.status?.lobby)
        check("the host starts the room", OnlinePlay.start() == null)
        check("they play together", wait(40) { OnlinePlay.status?.phase == NetplayPhase.PLAYING && friend.frames > 60 }, "${OnlinePlay.status?.phase}, ${friend.frames} frames, ${first.status.value.problem}")
        shot("19-online-playing")
        Pads.touch(Pad.RIGHT); delay(600); Pads.touch(0)
        check("the friend gets the host's buttons", friend.seen and 1 != 0, friend.seen)
        val together = friend.frames
        delay(3000)
        say("online, %.1f frames a second, %s ms, %d frames of delay".format((friend.frames - together) / 3.0, OnlinePlay.status?.roundTrip, OnlinePlay.status?.delay ?: -1))
        val state = friend.state
        friend.stop()
        check("the host plays on when the friend leaves", wait(20) { OnlinePlay.status?.phase == NetplayPhase.WAITING }, OnlinePlay.status?.phase)
        leave()
        check("leaving the game closes the room", OnlinePlay.status == null)

        // The friend hosts the same game from the state it has.
        if (state == null) return App.back()
        val second = NetplaySession.host(hosted, "A friend")
        second.attach(hosted.options, 60.0)
        val host = Friend(second, state)
        check("the friend's room opens", wait(20) { second.status.value.phase == NetplayPhase.WAITING }, second.status.value.phase)
        OnlinePlay.join(second.status.value.code ?: "")
        // The friend's lobby: the app finds the game, says it is ready, and the friend starts.
        check("the app is ready in the friend's lobby", wait(40) { second.status.value.lobby?.seats?.any { !it.you && it.status == "ready" } == true }, second.status.value.lobby)
        check("the friend starts", second.begin() == null)
        check("the app joins and finds the game by itself", wait(40) { OnlinePlay.status?.phase == NetplayPhase.PLAYING && App.playing?.id == game.id },
            "${OnlinePlay.status?.phase}, ${OnlinePlay.busy}, ${OnlinePlay.problem}")
        delay(1500)
        val before = middle()
        host.pressing = true; delay(900); host.pressing = false
        check("the host's A button reaches the app's game", red(middle()), "#%06X, then #%06X".format(before, middle()))
        host.stop()
        check("the game goes on alone when the host leaves", wait(20) { Session.online == null && App.playing != null }, App.notice)
        val after = Native.frames()
        check("and still runs", wait(5) { Native.frames() > after + 10 })
        leave()
        App.back()
    }

    /**
     * The room lobby (docs/online-cores.md, section 7), through the real lobby server with stand-in friends: everyone joins
     * first, then the host presses Start. `large`: a large console's rooms (GameCube between stand-ins, Arcade on the app);
     * otherwise the NES test program's, a seat moved, a late friend, and rooms with apps from before the lobby.
     */
    private suspend fun lobbies(large: Boolean) {
        library()
        if (large) largeLobbies() else smallLobbies()
    }

    private fun seats() = OnlinePlay.status?.lobby?.seats.orEmpty()

    /** A stand-in friend in a room's lobby: found the host's game, with the lobby. */
    private suspend fun friendJoins(code: String, name: String): NetplaySession {
        val room = NetplaySession.join(code, name)
        check("$name finds the room and its lobby", wait(30) { room.status.value.phase == NetplayPhase.FOUND } && room.lobbied, room.status.value.phase)
        return room
    }

    private suspend fun hostInLobby(game: Game, seconds: Int = 40): Boolean {
        OnlinePlay.host(game)
        val open = wait(seconds) { OnlinePlay.status?.lobby != null && OnlinePlay.status?.code != null && Session.stage == Session.Stage.Playing }
        check("a room for ${game.title} opens with its lobby", open, "${OnlinePlay.problem ?: OnlinePlay.status?.phase}, ${Session.stage}, ${Session.problem}")
        if (!open) { OnlinePlay.leave(); if (App.playing != null) leave() }
        return open
    }

    private suspend fun smallLobbies() {
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there for the lobby", false)
        if (!hostInLobby(nes)) return
        delay(3000)
        // This device can take a few seconds more to stop on a busy day: standing still for 2.5 seconds is what counts.
        var held = Native.frames()
        for (time in 1..5) { held = Native.frames(); delay(2500); if (Native.frames() - held <= 2) break }
        check("the host's game waits in the lobby", Native.frames() - held <= 2, "$held, then ${Native.frames()}")
        check("the lobby is over the game", com.samgoldsteinm.kestrellab.ui.lobbyShowing(OnlinePlay.status) && OnlinePlay.inLobby)
        shot("95-lobby-host")
        val code = OnlinePlay.status!!.code!!
        val hosted = OnlinePlay.status!!.game!!
        val builds = listOfNotNull(hosted.build)

        // Someone who leaves the lobby leaves the room as it was.
        val passing = friendJoins(code, "Passing by")
        check("a friend takes a seat in the lobby", wait(40) { seats().any { it.name == "Passing by" } }, seats())
        passing.leave()
        check("leaving the lobby frees the seat, and the room stays open", wait(30) { seats().none { it.name == "Passing by" } && OnlinePlay.status?.open == true }, seats())

        // A friend without the game: seated, and shown as missing it.
        val first = friendJoins(code, "A friend")
        check("the friend is seated, checking", wait(40) { seats().any { it.name == "A friend" && it.status == "checking" } }, seats())
        first.report("missing", builds, "To join, add your own copy of the game.")
        check("the host sees that the friend is missing the game", wait(20) { seats().any { it.name == "A friend" && it.status == "missing" } }, seats())
        check("Start waits until everyone is ready", OnlinePlay.start() != null)
        shot("95-lobby-missing")
        check("the friend's lobby lists the host and itself", wait(15) { first.status.value.lobby?.seats?.let { list -> list.any { it.seat == 1 } && list.any { it.you } } == true },
            first.status.value.lobby)
        first.accept(builds)
        val friend = Friend(first, null)
        check("the host sees that the friend is ready", wait(20) { seats().any { it.name == "A friend" && it.status == "ready" } }, seats())
        shot("95-lobby-ready")
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE; delay(2500); shot("95-lobby-ready-sideways")
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT; delay(2500); shot("95-lobby-ready-upright")
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; delay(1500)

        check("the friend sees itself in seat 2", wait(15) { first.status.value.lobby?.seats?.any { it.you && it.seat == 2 && it.status == "ready" } == true }, first.status.value.lobby)
        check("nothing plays before Start", friend.frames == 0, friend.frames)
        check("the host presses Start", OnlinePlay.start() == null)
        check("they play together after Start", wait(40) { OnlinePlay.status?.phase == NetplayPhase.PLAYING && friend.frames > 60 },
            "${OnlinePlay.status?.phase}, ${friend.frames} frames, ${first.status.value.problem}")
        check("the lobby goes at Start", !com.samgoldsteinm.kestrellab.ui.lobbyShowing(OnlinePlay.status) && first.status.value.lobby?.waiting == false)
        shot("95-lobby-playing")
        friend.pressing = true; delay(900); friend.pressing = false
        check("the friend's buttons are player 2's", friend.seen and 2 != 0, friend.seen)
        Pads.touch(Pad.RIGHT); delay(600); Pads.touch(0)
        check("the host's are player 1's", friend.seen and 1 != 0, friend.seen)

        // A friend who comes after Start drops into the game once ready, as small consoles always have.
        val late = friendJoins(code, "Late friend")
        late.accept(builds)
        val lateFriend = Friend(late, null)
        check("a late friend joins the game under way", wait(40) { lateFriend.frames > 30 && OnlinePlay.status?.players?.size == 3 },
            "${lateFriend.frames} frames, ${OnlinePlay.status?.players}, ${late.status.value.problem}")
        val state = friend.state
        lateFriend.stop()
        friend.stop()
        check("the host plays on when the friends leave", wait(20) { OnlinePlay.status?.phase == NetplayPhase.WAITING }, OnlinePlay.status?.phase)
        leave()

        // An app from before the lobby plays the old way, its hello starting the game, as today's apps do.
        if (hostInLobby(nes)) {
            val old = NetplaySession.joinAsOlder(OnlinePlay.status!!.code!!, "Old friend")
            check("an older app finds the room", wait(30) { old.status.value.phase == NetplayPhase.FOUND && !old.lobbied }, old.status.value.phase)
            old.accept()
            val oldFriend = Friend(old, null)
            check("an older app plays at once, the old way", wait(40) { OnlinePlay.status?.phase == NetplayPhase.PLAYING && oldFriend.frames > 60 && !com.samgoldsteinm.kestrellab.ui.lobbyShowing(OnlinePlay.status) },
                "${OnlinePlay.status?.phase}, ${oldFriend.frames} frames, ${old.status.value.problem}")
            shot("95-lobby-older-app")
            oldFriend.stop()
            leave()
        }

        // A host from before the lobby: the app joins and plays at once, as before (welcome v 2).
        if (state == null) return check("the friend had a state to host with", false)
        val oldHost = NetplaySession.hostAsOlder(hosted, "Old host")
        oldHost.attach(hosted.options, 60.0)
        val hostFriend = Friend(oldHost, state)
        check("the older host's room opens", wait(20) { oldHost.status.value.phase == NetplayPhase.WAITING && oldHost.status.value.code != null }, oldHost.status.value.phase)
        OnlinePlay.join(oldHost.status.value.code ?: "")
        check("the app joins a room without a lobby and plays at once", wait(40) { OnlinePlay.status?.phase == NetplayPhase.PLAYING && OnlinePlay.status?.lobby == null && App.playing?.id == nes.id },
            "${OnlinePlay.status?.phase}, ${OnlinePlay.status?.lobby}, ${OnlinePlay.problem}")
        hostFriend.stop()
        check("the game goes on alone when the older host leaves", wait(20) { Session.online == null && App.playing != null }, App.notice)
        leave()
    }

    private suspend fun largeLobbies() {
        // Between stand-ins: a GameCube room, where every device starts again at Start and no state is sent.
        val cube = GameDescription("Lobby test", GameSystem.GameCube.id, "0".repeat(64), null, 1024, "dolphin_libretro", build = OnlinePlay.build(GameSystem.GameCube))
        val builds = listOfNotNull(cube.build)
        val host = NetplaySession.host(cube, "Host")
        host.attach(emptyMap(), 60.0)
        val hostGame = Friend(host, null)
        fun hostSeats() = host.status.value.lobby?.seats.orEmpty()
        if (!wait(30) { host.status.value.code != null && host.status.value.phase == NetplayPhase.WAITING }) {
            check("a large console's room opens", false, host.status.value.problem)
            hostGame.stop(); return
        }
        val code = host.status.value.code!!
        val passing = friendJoins(code, "Passing by")
        check("a friend takes a seat in a large room's lobby", wait(40) { hostSeats().any { it.name == "Passing by" && it.status == "checking" } }, hostSeats())
        passing.leave()
        check("leaving the lobby leaves the large room as it was", wait(30) { hostSeats().size == 1 && host.status.value.open }, hostSeats())
        val first = friendJoins(code, "A friend")
        first.accept(builds)
        val friend = Friend(first, null)
        check("the friend is ready in the large room's lobby", wait(40) { hostSeats().any { it.name == "A friend" && it.status == "ready" } }, hostSeats())
        delay(2000)
        check("no match starts before Start", friend.frames == 0 && friend.restarts == 0 && hostGame.restarts == 0, "${friend.frames} ${friend.restarts} ${hostGame.restarts}")
        check("the host presses Start in a large room", host.begin() == null)
        check("Start begins the match: every device starts again", wait(40) { friend.frames > 60 && friend.restarts >= 1 && hostGame.restarts >= 1 },
            "${friend.frames} frames, ${friend.restarts} and ${hostGame.restarts} starts, ${first.status.value.problem}")
        // A late friend waits in the lobby until the host's Restart with everyone.
        val late = friendJoins(code, "Late friend")
        late.accept(builds)
        val lateFriend = Friend(late, null)
        check("a late friend is seated in a large room under way", wait(40) { hostSeats().any { it.name == "Late friend" && it.status == "ready" && !it.playing } }, hostSeats())
        val going = friend.frames
        delay(3000)
        check("and waits in the lobby while the match goes on", lateFriend.frames == 0 && late.status.value.lobby?.waiting == true && friend.frames > going + 30,
            "${lateFriend.frames}, ${late.status.value.lobby?.waiting}, ${friend.frames - going}")
        check("Restart with everyone", host.begin() == null)
        check("everyone plays the new match", wait(40) { lateFriend.frames > 60 && friend.restarts >= 2 && hostGame.restarts >= 2 },
            "${lateFriend.frames} frames, ${friend.restarts} and ${hostGame.restarts} starts, ${late.status.value.problem}")
        lateFriend.stop(); friend.stop(); hostGame.stop()

        // The app hosts the Space Invaders board's program: its lobby, then Start starts its game again for the match.
        val invaders = Library.games.firstOrNull { it.system == GameSystem.Arcade && it.fileName == "invaders.zip" } ?: run { say("the arcade test program isn't in the library"); return }
        if (!hostInLobby(invaders, 120)) return
        delay(2000)
        shot("96-lobby-large")
        val joiner = friendJoins(OnlinePlay.status!!.code!!, "A friend")
        joiner.accept(listOfNotNull(OnlinePlay.status?.game?.build))
        val stand = Friend(joiner, null)
        check("the friend is ready in the app's large room", wait(40) { seats().any { it.name == "A friend" && it.status == "ready" } }, seats())
        shot("96-lobby-large-ready")
        check("the app's host presses Start", OnlinePlay.start() == null)
        check("the app's game starts again for the match, and they play", wait(150) { OnlinePlay.status?.phase == NetplayPhase.PLAYING && stand.frames > 60 && stand.restarts >= 1 },
            "${OnlinePlay.status?.phase}, ${stand.frames} frames, ${OnlinePlay.problem}, ${joiner.status.value.problem}")
        shot("96-lobby-large-playing")
        stand.stop()
        wait(20) { Session.online == null }
        leave()
    }

    /** The page of covers: that it says it is looking, and what it finds. */
    private suspend fun covers(game: Game) {
        val online = Prefs.onlineCovers
        App.open(Page.Covers(game.id))
        say("SHOT 20-covers-looking")
        delay(5700)
        shot("20-covers")
        App.back()
        val boxes = runCatching { Art.search(GameSystem.Nes, "Micro Mages", ArtKind.Box) }.getOrNull()
        say("box art for Micro Mages: ${boxes?.covers?.size}, no answer from ${boxes?.silent}")
        val found = runCatching { Art.search(GameSystem.Nes, "Micro Mages", ArtKind.Wide) }.getOrNull()
        say("covers for Micro Mages: ${found?.covers?.size}, no answer from ${found?.silent}")
        if (Art.catalog) {
            val theirs = found?.covers.orEmpty().filter { it.from == "SteamGridDB" }
            check("SteamGridDB has covers to choose from", theirs.isNotEmpty() && theirs.first().let { Art.preview(it) } != null, "${theirs.size}, no answer from ${found?.silent}")
        }
        // A wide picture of our own: used where there is width for it, and gone with the rest when its artwork is removed.
        Prefs.onlineCovers = false
        val flat = File(KestrelApp.context.cacheDir, "wide-test.png")
        val paint = android.graphics.Bitmap.createBitmap(920, 430, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2060E0.toInt()) }
        flat.outputStream().use { paint.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        Art.choose(game, android.net.Uri.fromFile(flat), ArtKind.Wide)
        check("a game can have wide art of its own", wait(10) { Art.has(game.id, ArtKind.Wide) })
        check("it leads the game's page", Art.leading(game.id) == ArtKind.Wide, Art.leading(game.id))
        App.open(Page.GameDetails(game.id)); delay(1500)
        shot("20-artwork-page")
        App.back()
        Art.remove(game)
        check("its artwork can be removed", wait(10) { !Art.any(game.id) })
        flat.delete()
        Prefs.onlineCovers = online
    }

    /** A stand-in for a phone's browser: it fetches the page, joins with the code, walks the menus and plays. */
    private suspend fun phones(game: Game) {
        PhonePads.turn(true)
        check("phones can join", wait(10) { PhonePads.running }, PhonePads.problem)
        Prefs.settingsPart = SettingsPart.Controls
        App.open(Page.Settings); shot("45-phones"); App.back()
        val page = withContext(Dispatchers.IO) {
            runCatching {
                java.net.Socket("127.0.0.1", PhonePads.PORT).use {
                    it.getOutputStream().write("GET /?k=1 HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
                    it.getInputStream().readBytes().decodeToString()
                }
            }.getOrDefault("")
        }
        check("a phone gets the controller page", "200 OK" in page && "</html>" in page, page.length)
        val wrong = TestPad(if (PhonePads.code == "000000") "111111" else "000000")
        check("a wrong code is refused", wait(10) { wrong.said.any { "denied" in it } }, wrong.said.toList())
        wrong.close()
        val phone = TestPad(PhonePads.code)
        check("a phone joins as player 1", wait(10) { phone.said.any { "welcome" in it && "\"player\":1" in it } }, phone.said.toList())
        phone.held = 1 shl 6; delay(500); phone.held = 0
        check("its Start button opens the quick menu", wait(5) { App.quickMenu })
        phone.held = 1 shl 1; delay(500); phone.held = 0
        check("its B button closes it", wait(5) { !App.quickMenu })
        App.open(Page.GameDetails(game.id)); delay(2500)
        phone.held = 1; delay(500); phone.held = 0
        check("its A button starts a game", wait(20) { Session.stage == Session.Stage.Playing && App.playing != null })
        if (App.playing == null) { Session.play(game); wait(20) { Session.stage == Session.Stage.Playing } }
        check("it is told the console", wait(5) { phone.said.any { "\"system\":\"nes\"" in it } }, phone.said.lastOrNull())
        delay(1000)
        phone.held = 1 shl 14
        check("its buttons reach the game", wait(5) { (Pads.first[0] and Pad.RIGHT) != 0 }, Pads.first.toList())
        phone.held = 0
        check("and are let go", wait(5) { (Pads.first[0] and Pad.RIGHT) == 0 }, Pads.first.toList())
        phone.silent = true
        check("a phone that goes quiet is dropped, and the game waits", wait(8) { PhonePads.names.isEmpty() && Session.paused })
        phone.close()
        // This app as the controller of another Kestrel Lab: here, its own door, by the address its code shows.
        PadClient.connectAt("127.0.0.1", PhonePads.code)
        check("this phone connects as another device's controller", wait(10) { PadClient.phase == PadClient.Phase.Connected && PadClient.player == 1 },
            "${PadClient.phase} ${PadClient.player} ${PadClient.problem}")
        check("it is told the console played there", wait(5) { PadClient.system == GameSystem.Nes }, PadClient.system)
        shot("46-phone-as-controller")
        // The game waited for the phone that went quiet: it plays on for this one.
        Session.resume(); delay(500)
        Pads.touch(Pad.RIGHT)
        check("its touch buttons reach the other device's game", wait(5) { (Pads.first[0] and Pad.RIGHT) != 0 }, Pads.first.toList())
        Pads.touch(0)
        check("and are let go there", wait(5) { (Pads.first[0] and Pad.RIGHT) == 0 }, Pads.first.toList())
        PhonePads.names.keys.firstOrNull()?.let(PhonePads::remove)
        check("a phone the other device removes is told so", wait(5) { PadClient.phase == PadClient.Phase.Failed && PadClient.problem?.contains("let this phone go") == true },
            "${PadClient.phase} ${PadClient.problem}")
        PadClient.dismiss()
        check("and its place there is free", wait(5) { PhonePads.names.isEmpty() }, PhonePads.names.values.toList())
        leave()
        PhonePads.turn(false)
        check("the door closes", wait(5) { !PhonePads.running })
    }

    private class TestPad(code: String) {
        val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var held = 0
        @Volatile var silent = false
        @Volatile private var socket: java.net.Socket? = null

        init {
            kotlin.concurrent.thread {
                runCatching {
                    val line = java.net.Socket("127.0.0.1", PhonePads.PORT)
                    socket = line
                    val out = line.getOutputStream()
                    val input = java.io.DataInputStream(line.getInputStream())
                    out.write(("GET /pad HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray())
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.readUnsignedByte().toChar())
                    // The answer the standard gives for this key.
                    if ("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=" !in head) { said += "bad handshake"; return@thread }
                    fun send(text: String) {
                        val data = text.toByteArray()
                        val mask = byteArrayOf(1, 2, 3, 4)
                        out.write(byteArrayOf(0x81.toByte(), (data.size or 128).toByte()) + mask + ByteArray(data.size) { (data[it].toInt() xor mask[it % 4].toInt()).toByte() })
                    }
                    send("{\"t\":\"hello\",\"k\":\"$code\",\"name\":\"Test phone\",\"app\":\"browser\",\"v\":1}")
                    kotlin.concurrent.thread {
                        runCatching { while (!line.isClosed) { if (!silent) send("{\"t\":\"pad\",\"b\":$held,\"lx\":0,\"ly\":0,\"rx\":0,\"ry\":0,\"lt\":0,\"rt\":0}"); Thread.sleep(100) } }
                    }
                    while (true) {
                        input.readUnsignedByte()
                        val data = ByteArray(input.readUnsignedByte() and 127)
                        input.readFully(data)
                        said += data.decodeToString()
                    }
                }
            }
        }

        fun close() { runCatching { socket?.close() } }
    }

    /** The same folder as if it were in the cloud, where a file is only opened when its name doesn't say enough. */
    /**
     * What native code calls by name survives shrinking: RetroAchievements' answers and old iPhone games' SDL window.
     * Then a sign-in with an account that doesn't exist gets the server's answer, or a network one, but always one.
     */
    private suspend fun nativeCallbacks() {
        val ra = runCatching { Class.forName("com.samgoldsteinm.kestrellab.emulation.Achievements").declaredMethods.map { it.name }.toSet() }.getOrDefault(emptySet())
        check("RetroAchievements' answers keep their names", ra.containsAll(setOf("http", "event", "result")), ra.filter { it.length < 8 })
        val sdl = runCatching { Class.forName("org.libsdl.app.SDLActivity").declaredMethods.map { it.name }.toSet() }.getOrDefault(emptySet())
        check("old iPhone games' window keeps SDL's names", sdl.containsAll(setOf("nativeRunMain", "getContext", "setActivityTitle", "getManifestEnvironmentVariables", "isScreenKeyboardShown")), sdl.size)
        com.samgoldsteinm.kestrellab.emulation.Achievements.signIn("kestrel-selftest-nobody", "not-a-password")
        val answered = wait(45) { !com.samgoldsteinm.kestrellab.emulation.Achievements.signingIn }
        val problem = com.samgoldsteinm.kestrellab.emulation.Achievements.problem
        check("a RetroAchievements sign-in gets an answer", answered && problem != null && "kra_init" !in problem, problem)
    }

    private suspend fun cloud() {
        val before = Library.games.size
        val tree = DocumentsContract.buildTreeDocumentUri("${KestrelApp.context.packageName}.testcloud", "root")
        fun theirs() = Library.games.count { it.uri.startsWith(tree.toString()) }
        TestFolder.opened.clear()
        // The very games of the folder on the device, here to see what is downloaded: not to be left out as copies.
        com.samgoldsteinm.kestrellab.library.SameGame.watching = false
        Library.addFolder(tree)
        delay(1500)
        wait(60) { Library.progress == null }
        check("a cloud folder's games are found", theirs() > 20, theirs())
        check("only files whose names don't say enough are downloaded",
            TestFolder.opened.all { it.substringAfterLast('.') in setOf("zip", "md", "bin") || SystemFiles.named(it) != null }, TestFolder.opened.toList())
        check("a cloud folder has its name", Library.folderName(tree.toString()) == "selftest", Library.folderName(tree.toString()))
        TestFolder.opened.clear()
        Library.rescan()
        delay(1500)
        wait(60) { Library.progress == null }
        val again = TestFolder.opened.toList()
        check("nothing in it is downloaded twice", again.count { it.endsWith(".zip") } <= 1 && "notes.md" !in again.drop(again.indexOf("notes.md") + 1), again)
        Library.removeFolder(tree.toString())
        com.samgoldsteinm.kestrellab.library.SameGame.watching = true
        check("taking the cloud folder out leaves the rest", Library.games.size == before, "${Library.games.size} of $before")
    }

    /** Back to before a button turned the screen red. */
    private suspend fun rewind(game: Game) {
        Session.play(game, fresh = true)
        if (!wait(20) { Session.stage == Session.Stage.Playing }) return check("a game starts for rewind", false, Session.problem)
        delay(15_000)
        Pads.touch(Pad.A); delay(400); Pads.touch(0); delay(800)
        check("the screen is red before rewinding", red(middle()), "#%06X".format(middle()))
        Session.openRewind()
        check("rewind shows its moments", wait(15) { RewindPlace.count > 0 && RewindPlace.drawn }, "${RewindPlace.count}, ${Session.moments().none}")
        shot("40-rewind")
        val back = Session.moments().back
        val index = back.indices.filter { back[it] >= 2f }.minByOrNull { back[it] }
        check("they go back far enough", index != null, "${back.size}, the oldest ${back.firstOrNull()} s ago")
        if (index != null) {
            Session.goBack(index)
            check("the game plays on from a moment", wait(10) { !Session.paused && !Session.rewinding }, App.notice)
            delay(800)
            check("as it was then", blue(middle()), "#%06X".format(middle()))
            val from = Native.frames()
            check("and runs", wait(5) { Native.frames() > from + 10 })
        }
        leave()
    }

    private fun file(name: String, data: ByteArray): Uri =
        Uri.fromFile(File(KestrelApp.context.cacheDir, "selftest-files/$name").apply { parentFile!!.mkdirs(); writeBytes(data) })

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip -> for ((name, data) in files) { zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() } }
    }.toByteArray()

    /**
     * Arcade sets as the player's would be, made up here: lists of files with the checksums MAME's list gives (no ROM of
     * anyone's is in them), and zips of nothing. What each is taken for, its title, what it still needs, and the message
     * for a set MAME can't start. The running of a set is tried with ours (invaders.zip, above).
     */
    private suspend fun arcade() {
        fun items(set: String) = ArcadeSets.sets[set]?.crcs.orEmpty().mapIndexed { i, crc -> Library.ZipItem("rom$i", 1, crc) }
        fun kind(name: String, items: List<Library.ZipItem>) = ArcadeSets.kind(name, items)
        val sf2 = kind("sf2.zip", items("sf2"))
        check("an arcade set is known by its name", (sf2 as? ArcadeSets.Kind.Game)?.let { it.system == GameSystem.Arcade && it.set == "sf2" } == true, sf2)
        check("and titled as MAME titles it", ArcadeSets.title("sf2.zip", "sf2", GameSystem.Arcade) == "Street Fighter II: The World Warrior",
            ArcadeSets.title("sf2.zip", "sf2", GameSystem.Arcade))
        val renamed = kind("Street Fighter 2.zip", items("sf2"))
        check("a renamed set is known by its ROMs", (renamed as? ArcadeSets.Kind.Game)?.set == "sf2", renamed)
        check("a console game zipped under a set's name isn't an arcade game", kind("pacman.zip", listOf(Library.ZipItem("Pac.nes", 40976, 1))) == null)
        check("nor is a PC program", kind("invaders.zip", listOf(Library.ZipItem("INVADERS.EXE", 1, 1), Library.ZipItem("README.TXT", 1, 2))) == null)
        check("a BIOS set is kept, not listed", kind("neogeo.zip", items("neogeo")) is ArcadeSets.Kind.Support)
        check("a device set too", kind("qsound_hle.zip", items("qsound_hle")) is ArcadeSets.Kind.Support)
        val ikaruga = kind("ikaruga.zip", listOf(Library.ZipItem("ikaruga.bin", 1, 1), Library.ZipItem("ikaruga.pic", 1, 2)))
        check("a NAOMI set is a NAOMI game", (ikaruga as? ArcadeSets.Kind.Game)?.system == GameSystem.Naomi, ikaruga)
        check("titled Ikaruga", ArcadeSets.title("ikaruga.zip", null, GameSystem.Naomi) == "Ikaruga", ArcadeSets.title("ikaruga.zip", null, GameSystem.Naomi))
        val kofxi = kind("kofxi.zip", listOf(Library.ZipItem("ax3201p01.fmem1", 1, 1), Library.ZipItem("ax3201m01.mrom1", 1, 2)))
        check("an Atomiswave set is an Atomiswave game", (kofxi as? ArcadeSets.Kind.Game)?.system == GameSystem.Atomiswave, kofxi)
        check("the boards' BIOS sets go to System files", kind("awbios.zip", listOf(Library.ZipItem("bios0.ic23", 1, 1))) is ArcadeSets.Kind.BoardBios &&
            SystemFiles.named("naomi.zip")?.name == "dc/naomi.zip")
        val gauntleg = ArcadeSets.notIncluded("gauntleg.zip", listOf(Library.ZipItem("a", 1, 1), Library.ZipItem("b", 1, 2)))
        check("a set MAME has that this MAME doesn't include says so", gauntleg?.startsWith("Gauntlet Legends") == true, gauntleg)
        check("a disc is placed by MAME's name", ArcadeSets.discPlacement("cap-33s-2.chd", "")?.first == "cap-33s-2" && ArcadeSets.isNaomiDisc("gdl-0010.chd"))
        // What a game still needs: Metal Slug its BIOS set, which isn't here.
        val mslug = withContext(Dispatchers.IO) {
            val zip = file("mslug.zip", zip(*ArcadeSets.sets["mslug"]!!.crcs.indices.map { "rom$it" to byteArrayOf(it.toByte()) }.toTypedArray()))
            ArcadeSets.missing(Library.candidate(zip, "mslug.zip", File(zip.path!!).length(), GameSystem.Arcade))
        }
        check("a game says which BIOS set it still needs", mslug?.contains("neogeo.zip") == true, mslug)
        // The same set filed under the Neo Geo is made into a .neo by lithogen: ours has none of its ROMs, so it says so.
        val neo = withContext(Dispatchers.IO) {
            val zip = file("Neo Geo/mslug.zip", zip("readme.txt" to "no ROMs here".toByteArray()))
            runCatching { com.samgoldsteinm.kestrellab.library.NeoGeoSets.converted(Library.candidate(zip, "mslug.zip", File(zip.path!!).length(), GameSystem.NeoGeo)) }
                .exceptionOrNull()?.message
        }
        check("a Neo Geo set without its ROMs can't be made into a .neo, and says so", neo?.contains("couldn't be turned into a Neo Geo cartridge") == true, neo)
        check("a Neo Geo set may be filed under the Neo Geo or Arcade",
            com.samgoldsteinm.kestrellab.library.AddFiles.consoles("mslug.zip") == listOf(GameSystem.NeoGeo, GameSystem.Arcade))
        // Ours: one button, with COIN and START, on the screen and for a controller.
        val ours = Library.games.firstOrNull { it.fileName == "invaders.zip" }
        check("our arcade set is in the library, titled from MAME's list", ours?.system == GameSystem.Arcade && ours.title.startsWith("Space Invaders"), ours?.title)
        if (ours != null) {
            ArcadeSets.playing(ours)
            val named = com.samgoldsteinm.kestrellab.ui.consoleButtons(GameSystem.Arcade).map { it.second }
            check("its buttons are its own: one, with COIN and START", named == listOf("1", "COIN", "START"), named)
            ArcadeSets.playing(null)
        }
        // Last of MAME here: a set it can't start says why, rather than showing nothing.
        val broken = withContext(Dispatchers.IO) { file("sf2.zip", zip("readme.txt" to "not a ROM".toByteArray(), "notes.txt" to "nor this".toByteArray())) }
        Session.play(Library.candidate(broken, "sf2.zip", File(broken.path!!).length(), GameSystem.Arcade), fresh = true)
        wait(30) { Session.stage != Session.Stage.Loading }
        check("a set MAME can't start says what is missing", Session.stage == Session.Stage.Failed && Session.problem?.contains("ROM files are missing") == true,
            "${Session.stage}: ${Session.problem}")
        shot("22-arcade-problem")
        leave()
    }

    /** Manuals made here: a PDF and a CBZ, found by name, read, and left at a page. */
    private suspend fun manuals(known: Game) {
        fun page(canvas: android.graphics.Canvas, number: Int) {
            canvas.drawColor(android.graphics.Color.WHITE)
            canvas.drawText("Page $number", 60f, 200f, android.graphics.Paint().apply { textSize = 60f })
        }
        val pdf = android.graphics.pdf.PdfDocument().run {
            for (number in 1..3) startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(420, 595, number).create()).let { page(it.canvas, number); finishPage(it) }
            java.io.ByteArrayOutputStream().also { writeTo(it); close() }.toByteArray()
        }
        val pictures = (1..2).map { number ->
            val bitmap = android.graphics.Bitmap.createBitmap(420, 595, android.graphics.Bitmap.Config.ARGB_8888)
            page(android.graphics.Canvas(bitmap), number)
            "$number.png" to java.io.ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        val first = Library.games.first { it.title == "Copper Wings" }
        val second = Library.games.first { it.title == "Bright Harbor" }
        Manuals.add(listOf(file("Copper Wings (USA) - Manual.pdf", pdf), file("Bright Harbor.cbz", zip(*pictures.toTypedArray()))))
        check("a manual goes with the game it is named for", wait(10) { Manuals.of(first)?.extension == "pdf" && Manuals.of(second)?.extension == "cbz" }, App.notice)
        openManual(first)
        check("a PDF opens", wait(10) { ManualPlace.page == 0 && ManualPlace.pages == 3 }, "${ManualPlace.page} of ${ManualPlace.pages}")
        shot("41-manual")
        flick(-0.6f, 8)
        check("a swipe turns the page", wait(5) { ManualPlace.page == 1 }, ManualPlace.page)
        delay(1500); App.reading = null
        check("it closes", wait(5) { ManualPlace.page == -1 })
        openManual(first)
        check("and opens where it was left", wait(10) { ManualPlace.page == 1 }, ManualPlace.page)
        App.reading = null; wait(5) { ManualPlace.page == -1 }
        openManual(second)
        check("a CBZ opens", wait(10) { ManualPlace.page == 0 && ManualPlace.pages == 2 }, "${ManualPlace.page} of ${ManualPlace.pages}")
        shot("41-manual-cbz")
        App.reading = null; delay(700)
        App.open(Page.Manual(first.id)); shot("42-manual-page"); App.back(); delay(700)
        App.open(Page.Manuals); shot("42-manuals"); App.back()
        if (!ScreenScraper.ready) { say("ScreenScraper was not asked: this build has no login"); return }
        val found = runCatching { ScreenScraper.look(known) }
        // What it said, never the address it was asked at.
        val trouble = found.getOrNull()?.failure?.trouble ?: (found.exceptionOrNull() as? ScreenScraper.Failure)?.trouble
        say("ScreenScraper for ${known.title}: ${found.getOrNull()?.manuals?.size} manuals, trouble $trouble, ${found.exceptionOrNull()?.javaClass?.simpleName}")
        check("ScreenScraper accepts this app's login", trouble != ScreenScraper.Trouble.Login && trouble != ScreenScraper.Trouble.NotSetUp, trouble)
    }

    /** A backup and back, one from an iPhone, and saves of other emulators. */
    private suspend fun saves() {
        val context = KestrelApp.context
        val game = Library.games.first { it.title == "Copper Wings" }
        val ds = Library.games.first { it.system == GameSystem.Ds }
        val save = File(context.filesDir, "Saves/${game.id}.sav")
        val first = ByteArray(8192) { (it * 7).toByte() }
        val later = ByteArray(8192) { (it * 5).toByte() }
        save.parentFile!!.mkdirs()
        save.writeBytes(first)
        val backup = withContext(Dispatchers.IO) { SaveBackup.create(true) }
        val names = java.util.zip.ZipFile(backup).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        check("a backup has the saves and save states", "manifest.json" in names && names.any { it.startsWith("files/Saves/") } && names.any { it.startsWith("android/States/") }, names.size)
        // A file names the game as the iPhone does: a UUID in capitals.
        check("in the iPhone's layout", names.filter { it.startsWith("files/") }.all { Regex("files/(Saves/[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}\\.sav|GameSystems/[0-9A-F-]{36}/pcsx2/memcards/.+)").matches(it) }, names.firstOrNull { it.startsWith("files/") })
        save.writeBytes(later)
        val back = withContext(Dispatchers.IO) { SaveBackup.restore(Uri.fromFile(backup)) }
        check("restoring brings the save back", save.readBytes().contentEquals(first) && back.left.isEmpty(), "${back.files} files, ${back.games} games")
        check("and keeps what was there first", SaveBackup.existing().any { it.name.startsWith("Before restore") })

        val there = java.util.UUID.randomUUID().toString().uppercase()
        val stranger = java.util.UUID.randomUUID().toString().uppercase()
        val manifest = """{"created":"2026-12-12T10:00:00Z","games":[{"id":"$there","system":"${game.system.id}","title":"Copper Wings"},{"id":"$stranger","system":"gb","title":"Not Here"}],"includesStates":true,"version":1}"""
        val phone = file("phone.zip", zip("manifest.json" to manifest.toByteArray(), "files/Saves/$there.sav" to later, "files/Saves/$stranger.sav" to first,
            "files/States/$there/auto-0.state" to first))
        val got = withContext(Dispatchers.IO) { SaveBackup.restore(phone) }
        check("an iPhone's backup is matched by title and console", save.readBytes().contentEquals(later) && got.files == 1 && got.left == listOf("Not Here"), "${got.files}, ${got.left}")
        // Android itself won't open a zip with such a name in it, so nothing of it is used.
        val sly = file("sly.zip", zip("manifest.json" to manifest.toByteArray(), "files/Saves/$there.sav" to first, "android/Saves/$there/../../../escaped" to first))
        val outside = runCatching { withContext(Dispatchers.IO) { SaveBackup.restore(sly) } }
        check("a backup can't write outside its place", context.filesDir.walk().none { it.name == "escaped" }, outside.exceptionOrNull()?.message)
        save.writeBytes(later)
        val wrong = runCatching { withContext(Dispatchers.IO) { SaveBackup.restore(file("other.zip", zip("a.txt" to first))) } }.exceptionOrNull()
        check("another zip is refused", wrong is SaveProblem, wrong?.message)

        val footer = "|<--Snip above here to create a raw sav by excluding this DeSmuME savedata footer:".toByteArray() + ByteArray(24) + "|-DESMUME SAVE-|".toByteArray()
        val picked = listOf(file("Saves.zip", zip("RetroArch/Copper Wings (USA).srm" to first, "readme.txt" to later)), file("${ds.originalName}.dsv", later + footer))
        val scan = withContext(Dispatchers.IO) { SaveImport.scan(picked) }
        check("other emulators' saves find their games", scan.found.map { it.sure?.id } == listOf(game.id, ds.id) && scan.ignored == 1, "${scan.found.map { it.name to it.sure?.title }}, ${scan.ignored} left out")
        withContext(Dispatchers.IO) { SaveImport.commit(scan.found.mapNotNull { one -> one.sure?.let { one to it } }.toMap()) }
        val dsSave = File(context.filesDir, "Saves/${ds.id}/${ds.id}.sav")
        check("and go in", save.readBytes().contentEquals(first) && dsSave.exists() && dsSave.readBytes().contentEquals(later), dsSave.length())
        App.open(Page.SaveBackup); shot("43-save-backup"); App.back(); delay(700)
        App.open(Page.SaveImport); shot("43-save-import"); App.back()
        save.delete()
        dsSave.delete()
    }

    /**
     * Console extras with files made here: a made-up 3DS game encrypted with made-up keys is decrypted the way Play does
     * it, and the pages for 3DS updates and DLC and the Wii system backup open. Real games, keys and backups only on a device.
     */
    private suspend fun consoleExtras() {
        val context = KestrelApp.context
        val n3ds = com.samgoldsteinm.kestrellab.library.N3ds
        val crypto = com.samgoldsteinm.kestrellab.library.N3dsCrypto
        val folder = File(context.cacheDir, "selftest-3ds").apply { deleteRecursively(); mkdirs() }
        val encrypted = File(folder, "Kestrel Test.3ds")
        val keys = File(folder, "aes_keys.txt")
        val made = withContext(Dispatchers.IO) { crypto.makeTestGame(0, encrypted.path, File(folder, "plain.3ds").path, null, keys.path, null) }
        check("a made-up encrypted 3DS game is made", made == 0 && encrypted.isFile, made)
        val before = withContext(Dispatchers.IO) { crypto.info(encrypted.path) }
        check("it reads as encrypted", before?.encrypted == true, before?.titleId)
        val kept = n3ds.keysFile.takeIf { it.isFile }?.readBytes()
        val note = withContext(Dispatchers.IO) { runCatching { n3ds.addKeys(keys.readBytes()) } }
        check("the made-up keys go in as aes_keys.txt", note.isSuccess && n3ds.keysFile.isFile, note.exceptionOrNull()?.message)
        val game = Game("selftest-3ds", "Kestrel Test", GameSystem.N3ds, Uri.fromFile(encrypted).toString(), fileName = encrypted.name)
        val decryption = com.samgoldsteinm.kestrellab.emulation.N3dsDecryption
        check("Play would decrypt it first", withContext(Dispatchers.IO) { decryption.needs(game) })
        var highest = 0f
        val copy = withContext(Dispatchers.IO) { runCatching { decryption.run(game, { highest = maxOf(highest, it) }, { false }) } }
        val after = copy.getOrNull()?.let { withContext(Dispatchers.IO) { crypto.info(it.path) } }
        check("it is decrypted into Kestrel Lab's folder, with progress", after != null && !after.encrypted && highest >= 1f && encrypted.isFile,
            copy.exceptionOrNull()?.message ?: "$highest")
        check("the same title ID", after?.titleId == before?.titleId, after?.titleId)
        check("and then starts from that copy", withContext(Dispatchers.IO) { !decryption.needs(game) && decryption.ready(game) != null })
        decryption.noKeys = game; delay(800); shot("44-3ds-encrypted"); decryption.noKeys = null
        withContext(Dispatchers.IO) {
            decryption.forget(game)
            if (kept != null) n3ds.keysFile.writeBytes(kept) else n3ds.keysFile.delete()
            folder.deleteRecursively()
        }
        Library.games.firstOrNull { it.system == GameSystem.N3ds }?.let { three ->
            App.open(Page.AddOns(three.id)); delay(1500)
            check("a 3DS game's page has Updates and DLC", shown("Updates and DLC")); shot("44-3ds-updates-and-dlc"); App.back(); delay(700)
        }
        App.open(Page.WiiBackup); delay(1200)
        check("the Wii system backup page opens", shown("Choose nand.bin and keys.bin")); shot("44-wii-system-backup"); App.back(); delay(700)
    }

    /** Menu music starts, stops for a game, and comes back. */
    private suspend fun music(game: Game) {
        Prefs.music = true
        val sound = KestrelApp.context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        check("menu music plays", wait(40) { Music.sounding == "Glass" }, "${Music.sounding}, ringer ${sound.ringerMode}")
        App.open(Page.MenuMusic); shot("44-menu-music"); App.back()
        Session.play(game)
        check("and stops for a game", wait(5) { Music.sounding == null }, Music.sounding)
        wait(20) { Session.stage != Session.Stage.Loading }
        leave()
        check("then plays again", wait(10) { Music.sounding == "Glass" }, Music.sounding)
        Prefs.music = false
        check("until it is turned off", wait(5) { Music.sounding == null }, Music.sounding)
    }

    /**
     * The second cores (CoreChoice, cores/build-alternates.sh): each starts our test program for its console as a game's
     * own choice, runs it no faster than the console, and shows its picture, as `tryOut` does for the first cores. Then a
     * room's core stays the console's own whatever is chosen, and the Emulator cores page and a game's Core row.
     */
    private suspend fun secondCores() {
        val cores = com.samgoldsteinm.kestrellab.emulation.CoreChoice
        val nes = Library.games.first { it.fileName == "selftest.nes" }
        GameSettings.change(nes) { copy(core = "fceumm") }
        cores.setDefault(GameSystem.Snes, "bsnes")
        check("a game's own core is the one it starts on", cores.forGame(nes) == "fceumm", cores.forGame(nes))
        check("online, the console's own core whatever is chosen", cores.forGame(nes, online = true) == GameSystem.Nes.core, cores.forGame(nes, online = true))
        Library.games.firstOrNull { it.fileName == "selftest.sfc" }?.let { snes ->
            check("a console's default core is the one its games start on", cores.forGame(snes) == "bsnes", cores.forGame(snes))
            check("and online, the console's own", cores.forGame(snes, online = true) == GameSystem.Snes.core, cores.forGame(snes, online = true))
        }
        App.open(Page.EmulatorCores); delay(2000); shot("24-emulator-cores"); App.back()
        App.open(Page.GameSettings(nes.id)); shot("24-game-core"); App.back()
        GameSettings.change(nes) { copy(core = null) }
        cores.setDefault(GameSystem.Snes, null)
        val translated = android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true
        for (system in cores.consoles) {
            val game = Library.games.firstOrNull { it.system == system && it.fileName.startsWith("selftest") }
            if (game == null) { say("the second cores for ${system.label} were not tried: there is no program of ours for it"); continue }
            for (option in cores.options(system).drop(1)) {
                val name = "${option.name} (${system.label})"
                // As for ARMSX2: the translation of ARM code on the CI's emulator can't run a PS2 emulator's code generator.
                if (option.core == "play" && translated) { say("$name was not tried: this emulator translates ARM code, and the translation can't run it"); continue }
                // Translated, SwanStation draws only its BIOS's screen at a quarter speed. Beetle SuperGrafx with a PC Engine card
                // aborts here a moment in, inside the translation (a siglongjmp in libndk_translation, "setjmp cookie mismatch",
                // when neither the core nor the host uses setjmp), which would end this part; it passes with its own console's card.
                if (translated && (option.core == "swanstation" || (option.core == "mednafen_supergrafx" && system == GameSystem.PcEngine))) {
                    say("$name was not tried: this emulator's ARM translation can't run it here"); continue
                }
                if (!cores.canRun(option.core, game)) { say("$name was not tried: it needs a file of the console's own that the test has no stand-in for"); continue }
                GameSettings.change(game) { copy(core = option.core) }
                Session.play(game, fresh = true)
                wait(if (option.core == "play") 90 else 30) { Session.stage != Session.Stage.Loading }
                check("$name starts", Session.stage == Session.Stage.Playing && Session.core == option.core,
                    if (Session.stage == Session.Stage.Failed) Session.problem else "${Session.core}: ${Native.coreName()}")
                if (Session.stage != Session.Stage.Playing) { leave(); continue }
                // DeSmuME, Yabause and Play! interpret or translate a heavy machine: here only that they go on says anything.
                val slow = option.core in setOf("desmume", "yabause", "play", "mednafen_psx_hw") && translated
                if (slow) check("$name goes on", wait(90) { Native.frames() > 10 }, "${Native.frames()} frames")
                delay(2500)
                val from = Native.frames()
                val began = System.nanoTime()
                delay(5000)
                val rate = (Native.frames() - from) / ((System.nanoTime() - began) / 1e9)
                check("$name runs, no faster than it should", rate > (if (slow) 0 else 4) && rate < Native.rate() * 1.06,
                    "%.1f of %.1f frames a second".format(rate, Native.rate()))
                val colour = middle()
                if (system in turnsBlue || system in thorough && system != GameSystem.GameBoy && system != GameSystem.GameBoyColor)
                    check("$name shows its blue", blue(colour), "#%06X".format(colour))
                else say("$name shows #%06X".format(colour))
                say("SHOT 24-core-${option.core}-${system.id}")
                delay(2500)
                leave()
            }
            GameSettings.change(game) { copy(core = null) }
        }
        pokeDaisy()
        daisyButtons("tablet")
    }

    /**
     * PokeDaisy's companion core (PokeDaisy.kt): not offered for our GBA test program, which is no Pokémon game; never a
     * room's core; and, let through for this test alone, it starts the program, runs and shows its blue. The companion
     * itself needs a real Pokémon game, which the test has none of.
     */
    private suspend fun pokeDaisy() {
        val cores = com.samgoldsteinm.kestrellab.emulation.CoreChoice
        val daisy = com.samgoldsteinm.kestrellab.emulation.PokeDaisy
        val game = Library.games.firstOrNull { it.system == GameSystem.GameBoyAdvance && it.fileName.startsWith("selftest") }
            ?: run { say("PokeDaisy was not tried: there is no GBA program of ours"); return }
        check("PokeDaisy is not offered for a game that isn't a Pokémon game", withContext(Dispatchers.IO) { cores.options(game) }.none { it.core == daisy.CORE })
        GameSettings.change(game) { copy(core = daisy.CORE) }
        check("and a game that isn't one doesn't start on it", withContext(Dispatchers.IO) { cores.forGame(game) } == GameSystem.GameBoyAdvance.core)
        daisy.testProgram = game.id
        try {
            check("PokeDaisy is offered for a game it is let through for", withContext(Dispatchers.IO) { cores.options(game) }.any { it.core == daisy.CORE })
            check("online, mGBA whatever is chosen", withContext(Dispatchers.IO) { cores.forGame(game, online = true) } == GameSystem.GameBoyAdvance.core)
            Session.play(game, fresh = true)
            wait(30) { Session.stage != Session.Stage.Loading }
            check("PokeDaisy starts our GBA program", Session.stage == Session.Stage.Playing && Session.core == daisy.CORE,
                if (Session.stage == Session.Stage.Failed) Session.problem else "${Session.core}: ${Native.coreName()}")
            if (Session.stage == Session.Stage.Playing) {
                delay(2500)
                val from = Native.frames()
                val began = System.nanoTime()
                delay(5000)
                val rate = (Native.frames() - from) / ((System.nanoTime() - began) / 1e9)
                check("PokeDaisy runs, no faster than it should", rate > 4 && rate < Native.rate() * 1.06, "%.1f of %.1f frames a second".format(rate, Native.rate()))
                val colour = middle()
                check("PokeDaisy shows its blue", blue(colour), "#%06X".format(colour))
                say("SHOT 24-core-pokedaisy-gba")
                delay(2500)
            }
            leave()
        } finally {
            daisy.testProgram = null
            GameSettings.change(game) { copy(core = null) }
        }
    }

    /**
     * PokeDaisy's DAISY and MENU touch buttons (PokeDaisy.kt, TouchPad's companionFaces) on our Game Boy and GBA programs,
     * upright and sideways, in the console's own housing and in Full view (the glass buttons are Full view now): pictures,
     * to see that they clear the other buttons and the picture and keep inside the safe area.
     */
    private suspend fun daisyButtons(device: String) {
        val daisy = com.samgoldsteinm.kestrellab.emulation.PokeDaisy
        val activity = screen ?: return
        val turns = listOf("upright" to android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            "sideways" to android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        for (system in listOf(GameSystem.GameBoy, GameSystem.GameBoyAdvance)) {
            val game = Library.games.firstOrNull { it.system == system && it.fileName.startsWith("selftest") }
                ?: run { say("the PokeDaisy buttons on ${system.label} were not shown: there is no program of ours"); null } ?: continue
            daisy.testProgram = game.id
            GameSettings.change(game) { copy(core = daisy.CORE) }
            try {
                for ((side, turn) in turns) {
                    activity.requestedOrientation = turn
                    delay(3000)
                    for (style in listOf("console", "full")) {
                        TouchControls.setFullView(system, style == "full")
                        Session.play(game, fresh = true)
                        wait(30) { Session.stage != Session.Stage.Loading }
                        if (Session.stage != Session.Stage.Playing || Session.core != daisy.CORE) {
                            check("PokeDaisy starts for its buttons (${system.label}, $side, $style)", false, Session.problem.ifEmpty { Session.core })
                            leave(); continue
                        }
                        delay(2500)
                        shot("25-daisy-$device-${system.id}-$side-$style")
                        leave()
                    }
                }
            } finally {
                activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                Prefs.setConsoleChoice("display", system, null)
                daisy.testProgram = null
                GameSettings.change(game) { copy(core = null) }
            }
        }
        delay(2000)
    }

    private suspend fun leave() {
        Session.leave()
        delay(1800)
    }

    /**
     * A stand-in Game Boy at the far end of a link cable, answering as the cable's other end would (cores/patches/mgba-0002):
     * it clocks a byte, takes the app's answer, then answers the byte the app clocks with $C3 and clocks its next.
     */
    private class CableEnd {
        @Volatile var session: com.samgoldsteinm.kestrellab.netplay.LinkSession? = null
        private var expecting = false
        private var next = 0x11
        val sent = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val answers = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val clocked = java.util.concurrent.CopyOnWriteArrayList<Int>()

        fun arrived(bytes: ByteArray) = synchronized(this) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                if (expecting) { expecting = false; answers += value }
                else { clocked += value; session?.send(byteArrayOf(0xC3.toByte())); clock() }
            }
        }

        fun clock() = synchronized(this) {
            val value = next
            next = (next + 0x25) and 0xFF
            sent += value
            expecting = true
            session?.send(byteArrayOf(value.toByte()))
        }
    }

    /**
     * The link cable ("link"): our own Game Boy program (tools/make_test_roms.py, link/link.gb) against a stand-in at the far
     * end, through the real lobby: the app's cable room with the stand-in joining, then the stand-in's with the app joining.
     * Each byte both ways is checked, as the clock and as the answer. Then PokeDaisy's core, by the host's door alone.
     */
    private suspend fun linkCable() {
        library()
        // The page, upright and sideways, for the pictures.
        Library.games.firstOrNull { it.system == GameSystem.GameBoy && it.fileName.startsWith("selftest") }?.let { gb ->
            App.open(Page.Online(gb.id)); delay(1500); shot("90-link-page")
            screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE; delay(2500); shot("90-link-page-sideways")
            screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; delay(1500)
            App.back()
        }
        val cable = com.samgoldsteinm.kestrellab.emulation.LinkCable
        val program = KestrelApp.context.assets.open("netplay/link/link.gb").use { it.readBytes() }
        val file = File(KestrelApp.context.filesDir, "link-test/link.gb").apply { parentFile?.mkdirs(); writeBytes(program) }
        val game = Game(id = "selftest-link", title = "Link test", system = GameSystem.GameBoy, uri = Uri.fromFile(file).toString(), fileName = "link.gb", size = file.length())
        val far = GameDescription("Link test", GameSystem.GameBoy.id, null, null, file.length(), "mgba_libretro")
        for (appHosts in listOf(true, false)) {
            val how = if (appHosts) "the app's room" else "the stand-in's room"
            val end = CableEnd()
            if (appHosts) {
                cable.host(game)
                if (!wait(30) { cable.status?.phase == NetplayPhase.WAITING && cable.status?.code != null && Session.stage == Session.Stage.Playing }) {
                    check("a cable room opens ($how)", false, "${cable.problem ?: cable.status?.phase}, ${Session.stage}, ${Session.problem}")
                    cable.leave(); if (App.playing != null) leave()
                    continue
                }
                check("a cable room opens ($how)", true)
                shot("91-link-waiting")
                val before = Native.frames()
                check("the game plays with no one on the cable ($how)", wait(5) { Native.frames() > before + 10 })
                end.session = com.samgoldsteinm.kestrellab.netplay.LinkSession.join(cable.status!!.code!!, far, "A friend", end::arrived)
            } else {
                val room = com.samgoldsteinm.kestrellab.netplay.LinkSession.host(far, "A friend", end::arrived)
                end.session = room
                if (!wait(30) { room.status.value.phase == NetplayPhase.WAITING && room.status.value.code != null }) {
                    check("a cable room opens ($how)", false, room.status.value.problem ?: room.status.value.phase)
                    room.leave()
                    continue
                }
                cable.join(game, room.status.value.code!!)
            }
            val linked = wait(40) { cable.status?.phase == NetplayPhase.PLAYING && end.session?.status?.value?.phase == NetplayPhase.PLAYING && Session.stage == Session.Stage.Playing }
            check("the cable is in ($how)", linked, "${cable.status?.phase}, ${end.session?.status?.value?.phase}, ${cable.problem}, ${end.session?.status?.value?.problem}")
            if (linked) {
                delay(1500)
                withContext(Dispatchers.IO) { end.clock() }
                // A round is the game answering the far end's clock, then clocking its own and waiting for the answer: the
                // next round's answer only comes once the game has taken the last one. (mGBA gives no Game Boy memory to read.)
                val went = wait(30) { end.answers.size >= 6 && end.clocked.size >= 6 }
                say("link ($how): sent ${end.sent.take(8)}, answers ${end.answers.take(8)}, clocked ${end.clocked.take(8)}, round trip ${cable.status?.roundTrip} ms")
                check("bytes go both ways on the cable, round after round ($how)", went, "${end.answers.size} answers, ${end.clocked.size} clocked")
                check("the far end's clock gets the game's answer, \$A1 ($how)", end.answers.isNotEmpty() && end.answers.all { it == 0xA1 }, end.answers.take(8))
                val pairs = end.clocked.size.coerceAtMost(end.sent.size)
                check("the game clocks back the byte it was sent, plus one ($how)", pairs > 0 && (0 until pairs).all { end.clocked[it] == (end.sent[it] + 1) and 0xFF },
                    "${end.sent.take(8)} / ${end.clocked.take(8)}")
                shot(if (appHosts) "92-link-playing" else "93-link-joined")
                Session.pause(); delay(800); shot("94-link-menu-${if (appHosts) "host" else "joiner"}"); Session.resume()
            }
            end.session?.leave()
            val after = Native.frames()
            check("the game plays on when the far end unplugs ($how)", wait(20) { if (appHosts) cable.status?.phase == NetplayPhase.WAITING else cable.status == null } && wait(5) { Native.frames() > after + 10 },
                "${cable.status?.phase}, ${Native.frames() - after} frames")
            leave()
            check("leaving the game ends the cable room ($how)", wait(5) { cable.status == null }, cable.status?.phase)
            cable.leave()
        }

        // PokeDaisy's core (mGBA inside, with our patches): the same program, its cable worked from here by hand.
        val root = File(KestrelApp.context.filesDir, "link-daisy").apply { deleteRecursively(); mkdirs() }
        val problem = withContext(Dispatchers.IO) {
            Native.start("lib${com.samgoldsteinm.kestrellab.emulation.PokeDaisy.CORE}_libretro.so", program, file.path, File(root, "system").apply { mkdirs() }.path,
                File(root, "saves").apply { mkdirs() }.path, "", File(root, "content").apply { mkdirs() }.path, arrayOf("mgba_skip_bios", "ON"), false)
        }
        check("PokeDaisy's core starts the link program", problem == null, problem)
        if (problem != null) return
        Native.run(true)
        delay(1000)
        val plugged = withContext(Dispatchers.IO) { Native.link(true) }
        check("PokeDaisy's core has a link cable", plugged)
        if (plugged) {
            val answers = mutableListOf<Int>()
            val clocked = mutableListOf<Int>()
            withContext(Dispatchers.IO) {
                for (round in 0 until 5) {
                    Native.linkGive(byteArrayOf((0x40 + round).toByte()))
                    val got = mutableListOf<Int>()
                    val until = System.nanoTime() + 5_000_000_000L
                    while (got.size < 2 && System.nanoTime() < until) Native.linkTake(50)?.forEach { got += it.toInt() and 0xFF }
                    if (got.size < 2) break
                    answers += got[0]; clocked += got[1]
                    Native.linkGive(byteArrayOf(0xC3.toByte()))
                }
            }
            say("link on PokeDaisy: answers $answers, clocked $clocked")
            check("PokeDaisy's cable answers and clocks", answers.size == 5 && answers.all { it == 0xA1 } && clocked == (0 until 5).map { 0x41 + it }, "$answers / $clocked")
            withContext(Dispatchers.IO) { Native.link(false) }
        }
        withContext(Dispatchers.IO) { Native.run(false); Native.stop() }
        root.deleteRecursively()
    }

    private fun middle(): Int {
        val data = Native.picture() ?: return 0
        return data[3 + data[0] * (data[1] / 2) + data[0] / 2] and 0xFFFFFF
    }

    private fun blue(colour: Int) = (colour and 255) > 150 && (colour shr 16) < 100
    private fun red(colour: Int) = (colour shr 16) > 120 && (colour and 255) < 100

    /**
     * Full view with the console's own buttons, as on the iPhone, for a few consoles of different shapes: the picture as
     * large as it fits and the buttons over it, with the shortcuts beside L and R or above the controls. Then the Touch
     * controls sheet, and Move overlay buttons. The buttons must be there and tappable: tapping the overlay's MENU pauses.
     */
    private suspend fun fullView(side: String) {
        for (system in listOf(GameSystem.Nes, GameSystem.Snes, GameSystem.Genesis, GameSystem.N64, GameSystem.GameCube, GameSystem.Ps1, GameSystem.GameBoyAdvance)) {
            val game = Library.games.firstOrNull { it.system == system && it.fileName.startsWith("selftest") } ?: continue
            TouchControls.setFullView(system, true)
            TouchControls.setLook(system, OverlayLook.Console)
            Session.play(game)
            if (!wait(60) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) {
                say("${system.label} didn't start for Full view: ${Session.problem}")
                leave(); Prefs.setConsoleChoice("display", system, null); continue
            }
            delay(2500)
            // As large as it fits: nearly the whole width or height of the screen (the status bar may keep a strip).
            // Android's own screens can crash and start again while the CI's emulator updates its apps. The app then pauses the
            // game, as it should, which may be before its first picture: the test goes on once, and waits for the picture.
            if (placed() == null) {
                if (Session.paused) { say("${system.label} was paused by Android before its first picture"); Session.resume() }
                wait(10) { placed() != null }
            }
            val view = screen?.window?.decorView
            val at = placed()
            check("${system.label} Full view ($side): the picture is as large as it fits", view != null && at != null &&
                (at[2] >= view.width * 0.94f || at[3] >= view.height * 0.94f), "${at?.toList()} on ${view?.width}x${view?.height}")
            shot("50-full-$side-${system.id}")
            if (system == GameSystem.Snes) {
                Session.pause(); TouchControls.sheet = true; delay(600); shot("51-touch-controls-$side")
                com.samgoldsteinm.kestrellab.Prefs.editorTourSeen = true
                TouchControls.editing = true; shot("52-move-overlay-$side"); TouchControls.editing = false
                Session.resume()
            }
            leave()
            Prefs.setConsoleChoice("display", system, null)
            Prefs.setConsoleChoice("overlayLook", system, null)
        }
    }

    // ---- The touch-control editor ("touch-editor") ---------------------------------------------------------------------

    /** Where the editor shows a part of the controls (its name for a screen reader is "Part <name>"), in the window. */
    private fun part(name: String): androidx.compose.ui.geometry.Rect? =
        nodes().lastOrNull { node -> wordsOf(node).any { it == "Part $name" } }?.boundsInWindow

    /** Whether some words on screen are exactly `text`. */
    private fun exactly(text: String) = nodes().any { node -> wordsOf(node).any { it == text } }

    /** A finger put down at `from`, slid by `by` pixels over a quarter of a second, and lifted. */
    private suspend fun drag(from: androidx.compose.ui.geometry.Offset, by: androidx.compose.ui.geometry.Offset) {
        val view = screen?.window?.decorView ?: return
        val began = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, at: androidx.compose.ui.geometry.Offset) {
            val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, from)
        for (step in 1..15) { delay(16); send(android.view.MotionEvent.ACTION_MOVE, from + by * (step / 15f)) }
        delay(120)
        send(android.view.MotionEvent.ACTION_UP, from + by)
        delay(700)
    }

    /** A finger held on `at` while `seen` is read, then lifted. */
    private suspend fun <T> holding(at: androidx.compose.ui.geometry.Offset, seen: () -> T): T {
        val view = screen?.window?.decorView ?: return seen()
        val began = android.os.SystemClock.uptimeMillis()
        fun send(action: Int) {
            val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN)
        delay(400)
        val value = seen()
        send(android.view.MotionEvent.ACTION_UP)
        delay(300)
        return value
    }

    /** A controller's button, down and up, the way a real one reaches the app. */
    private suspend fun padButton(code: Int) {
        val main = screen as? MainActivity ?: return
        main.phoneKey(1, code, true, 0); delay(60)
        main.phoneKey(1, code, false, 0); delay(250)
    }

    /**
     * The touch-control editor on the SNES test program in Full view, sideways then upright: the guided tour the first time,
     * the d-pad dragged by a finger and made larger, an A+B combo added and locked (a locked part doesn't move), all kept
     * for this game alone and used in the game (a finger on the combo holds A and B); upright, the d-pad chosen and moved
     * with a controller's buttons; then More's Reset everything, after which the game has its console's plain layout again.
     */
    private suspend fun touchEditor() {
        // Run on its own straight after the emulator starts, the system's own start-up can make the window again mid-way.
        val booted = android.os.SystemClock.elapsedRealtime()
        if (booted < 180_000) delay(180_000 - booted)
        library()
        val game = Library.games.firstOrNull { it.system == GameSystem.Snes && it.fileName.startsWith("selftest") }
            ?: return check("the SNES test program is there", false)
        val system = game.system
        val dp = KestrelApp.context.resources.displayMetrics.density
        TouchControls.setFullView(system, true)
        TouchControls.setLook(system, OverlayLook.Console)
        com.samgoldsteinm.kestrellab.Prefs.setConsoleChoice("overlay", system, null)
        TouchControls.dropOwn(game)
        com.samgoldsteinm.kestrellab.Prefs.editorTourSeen = false
        var combo: androidx.compose.ui.geometry.Offset? = null
        suspend fun start(side: String): Boolean {
            screen?.requestedOrientation = if (side == "sideways") android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            delay(2500)
            Session.play(game)
            val ok = wait(60) { Session.stage != Session.Stage.Loading } && Session.stage == Session.Stage.Playing
            check("the SNES test program starts in Full view ($side)", ok, Session.problem)
            if (ok) delay(2500)
            return ok
        }
        suspend fun edit() { Session.pause(); delay(600); TouchControls.editing = true; delay(1800) }

        // Sideways: the tour, a finger's drag and Larger, a combo added and locked, saved for this game.
        if (start("sideways")) {
            edit()
            check("the guided tour shows the first time", shown("Step 1 of 5"), seen("Step"))
            shot("60-editor-tour")
            repeat(4) { press("Next") }
            check("the tour has five steps", shown("Step 5 of 5"), seen("Step"))
            press("Start editing")
            check("the tour is put away and not shown again", com.samgoldsteinm.kestrellab.Prefs.editorTourSeen && !shown("Step 1 of 5"))
            shot("61-editor-sideways")
            val before = part("D-pad")
            check("the editor names the d-pad where it is", before != null)
            if (before != null) {
                drag(before.center, androidx.compose.ui.geometry.Offset(60 * dp, -40 * dp))
                val moved = part("D-pad")
                check("a finger drags the d-pad", moved != null && kotlin.math.abs(moved.center.x - before.center.x - 60 * dp) < 12 * dp &&
                    kotlin.math.abs(moved.center.y - before.center.y + 40 * dp) < 12 * dp, "${before.center} to ${moved?.center}")
                check("the chosen part's name shows on the card", exactly("D-pad"))
                press("Larger"); press("Larger")
                val bigger = part("D-pad")
                check("Larger makes it larger", bigger != null && moved != null && bigger.width > moved.width * 1.12f, "${moved?.width} to ${bigger?.width}")
            }
            press("Add"); delay(400)
            check("Add offers the quick combo A+B", shown("Quick combos") && shown("A+B"))
            shot("62-editor-add-sideways")
            press("A+B"); delay(800)
            val added = part("A+B")
            check("the combo is on the controls", added != null)
            press("Options"); delay(500)
            check("its options are there", shown("Lock in place") && shown("Opacity") && shown("Delete button"))
            shot("63-editor-options-sideways")
            press("Lock in place"); press("Done")
            if (added != null) {
                drag(added.center, androidx.compose.ui.geometry.Offset(80 * dp, 0f))
                val still = part("A+B")
                check("a locked part stays where it is", still != null && kotlin.math.abs(still.center.x - added.center.x) < 2 * dp, "${added.center} to ${still?.center}")
                combo = added.center
            }
            press("Save for this game"); delay(800)
            val own = TouchControls.layout(game)
            val pad = own.spot("D-pad", true)
            check("it is kept for this game alone", TouchControls.ownLayout(game) && pad.dx > 40f && pad.scale > 1.1f &&
                own.extras.map { it.label to it.bits } == listOf("A+B" to (Pad.A or Pad.B)) && own.spot(own.extras[0].id, true).locked, own.write())
            check("the console's own layout is untouched", TouchControls.layout(system).empty)
            Session.resume(); delay(2000)
            shot("64-editor-in-game-sideways")
            combo?.let { at -> check("in the game, a finger on the combo holds A and B", holding(at) { Pads.touching } == (Pad.A or Pad.B), Pads.touching) }
            leave()
        }

        // Upright: the game's own layout comes back; a controller chooses the d-pad and moves it; then Reset everything.
        if (start("upright")) {
            edit()
            check("the tour is not shown a second time", !shown("Step 1 of 5"))
            check("upright, the game's own layout is being edited, with its combo", shown("This game's own layout") && part("A+B") != null)
            val before = part("D-pad")
            if (before != null) {
                drag(before.center, androidx.compose.ui.geometry.Offset.Zero) // touched to choose it
                padButton(android.view.KeyEvent.KEYCODE_BUTTON_Y)
                check("with a controller, Y moves the chosen part", shown("Moving: the d-pad moves it · A or Y lets it go"))
                repeat(5) { padButton(android.view.KeyEvent.KEYCODE_DPAD_RIGHT) }
                padButton(android.view.KeyEvent.KEYCODE_BUTTON_A)
                val moved = part("D-pad")
                check("the controller's d-pad moved it right", moved != null && moved.center.x - before.center.x > 14 * dp, "${before.center} to ${moved?.center}")
                check("the d-pad is the chosen part", exactly("D-pad"))
                padButton(android.view.KeyEvent.KEYCODE_BUTTON_R1)
                check("R chooses the next part", !shown("Moving:") && !exactly("D-pad") && seen("L and R choose") != null)
                shot("65-editor-controller-upright")
            } else check("the editor names the d-pad upright", false)
            press("Save for this game"); delay(800)
            App.controller = false
            check("upright is kept apart from sideways", TouchControls.layout(game).spot("D-pad", false).dx > 14f && TouchControls.layout(game).spot("D-pad", true).dx > 40f,
                TouchControls.layout(game).write())
            Session.resume(); delay(2000)
            shot("66-editor-in-game-upright")
            edit()
            press("More…"); delay(400)
            shot("67-editor-more-upright")
            press("Reset everything")
            check("Reset everything takes the combo away", part("A+B") == null)
            press("Save"); delay(800)
            check("after Reset and Save the game has the console's plain layout", !TouchControls.ownLayout(game) && TouchControls.layout(game).empty,
                TouchControls.layout(game).write())
            Session.resume(); delay(2000)
            shot("68-editor-reset-upright")
            leave()
        }
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        delay(1500)
        Prefs.setConsoleChoice("display", system, null)
        Prefs.setConsoleChoice("overlayLook", system, null)
    }

    // ---- Controllers ("controllers"): the QR code, motion, the Wii's MotionPlus and the 3D mapping ----------------------

    /** A grey picture as a camera gives it (one byte a pixel), with `text`'s QR code in it, a little to one side and uneven. */
    private fun qrPicture(text: String, width: Int, height: Int): ByteArray {
        val code = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 4))
        val square = minOf(width, height) * 2 / 3 / code.width
        val left = width / 2 - code.width * square / 2 + 30
        val top = height / 2 - code.height * square / 2 - 10
        val random = java.util.Random(7)
        return ByteArray(width * height) { at ->
            val x = at % width; val y = at / width
            val mx = (x - left) / square; val my = (y - top) / square
            val dark = x >= left && y >= top && mx < code.width && my < code.height && code.get(mx, my)
            ((if (dark) 40 else 190 + x * 40 / width) + random.nextInt(16)).coerceIn(0, 255).toByte()
        }
    }

    /** A finger on the first thing on screen whose words begin with `start`. */
    private suspend fun pressStarting(start: String): Boolean {
        val words = nodes().flatMap(::wordsOf).firstOrNull { it.startsWith(start) } ?: return false
        // Scrolled onto the screen first, by the list holding it, as a screen reader scrolls it.
        repeat(8) {
            val node = nodes().lastOrNull { node -> wordsOf(node).any { it == words } } ?: return false
            val height = screen?.window?.decorView?.height ?: return false
            val y = node.boundsInWindow.center.y
            if (node.boundsInWindow.height > 0f && y in 120f..height - 120f) return press(words)
            var holder: androidx.compose.ui.semantics.SemanticsNode? = node.parent
            while (holder != null && holder.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) == null) holder = holder.parent
            val scroll = holder?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy)?.action ?: return press(words)
            scroll(0f, node.positionInWindow.y + node.size.height / 2f - height / 2f); delay(900)
        }
        return press(words)
    }

    /** A rotation vector, as Android gives it, for a device lying flat and turned `degrees` to the right. */
    private fun turnedRight(degrees: Float): FloatArray {
        val half = Math.toRadians(-degrees / 2.0)
        return floatArrayOf(0f, 0f, kotlin.math.sin(half).toFloat(), kotlin.math.cos(half).toFloat())
    }

    /**
     * The controllers part ("controllers"): another Kestrel Lab's QR code read from a camera's picture and the scanner shown;
     * this app as a phone controller paired with its own door by the code, its Motion switch, and in the Wii test program
     * its aim and motion from stand-in sensors reaching the game's pointer and Dolphin; then this device's own motion and aim
     * for Player 1, MotionPlus and stick gestures reaching Dolphin, Recenter and the Wii rows of the pause card; then the 3D
     * mapping, sideways and upright. No real camera, sensor or controller: stand-ins feed the same doors.
     */
    private suspend fun controllers() {
        val booted = android.os.SystemClock.elapsedRealtime()
        if (booted < 180_000) delay(180_000 - booted)
        library()
        val state = { Native.inputState()?.toList() ?: emptyList() }
        // Only the stand-ins below: the emulator's own sensors would aim from wherever its device lies.
        com.samgoldsteinm.kestrellab.emulation.WiiMotion.DeviceSensors.standIn = true

        // The QR code, as the other device shows it, read from a picture as the camera would give it.
        PhonePads.turn(true)
        check("phones can join", wait(10) { PhonePads.running }, PhonePads.problem)
        val link = "http://127.0.0.1:${PhonePads.PORT}/?k=${PhonePads.code}"
        val read = com.samgoldsteinm.kestrellab.ui.QrCodes.read(qrPicture(link, 640, 480), 640, 480)
        check("a QR code is read from a camera's picture", read == link, read)
        check("and known as another Kestrel Lab's", read != null && com.samgoldsteinm.kestrellab.ui.QrCodes.isPadLink(read))
        check("a code from elsewhere is not", !com.samgoldsteinm.kestrellab.ui.QrCodes.isPadLink("https://example.com/?k=123456x"))
        Prefs.settingsPart = SettingsPart.Controls
        App.open(Page.Settings); delay(2500)
        check("Settings offers to scan the other device's QR code", pressStarting("Scan its QR code"))
        delay(2500)
        check("the scanner shows", shown("Scan the QR code"), seen("camera"))
        shot("70-qr-scanner")
        press("Cancel"); delay(800)
        check("Cancel puts it away", !shown("Scan the QR code"))
        App.back(); delay(800)

        // Paired by what the code holds: this app as its own controller, its Motion switch in the menus.
        PadClient.connectAt(read ?: link, "")
        check("the scanned code pairs this phone as a controller", wait(10) { PadClient.phase == PadClient.Phase.Connected && PadClient.player == 1 },
            "${PadClient.phase} ${PadClient.player} ${PadClient.problem}")
        delay(1500)
        check("the controller screen has a Motion switch", shown("Motion off"), seen("Motion"))
        press("Motion off")
        check("which turns this phone's motion on", PadClient.sendsMotion && shown("Motion on"))
        shot("71-phone-controller-motion")
        press("Motion on")
        check("and off", !PadClient.sendsMotion)

        val wii = Library.games.firstOrNull { it.system == GameSystem.Wii && it.fileName.startsWith("selftest") }
            ?: return check("the Wii test program is there", false)
        GameSettings.change(wii) { copy(wiiMotionPlus = false, wiiMotion = false, wiiAim = true, wiiGestures = false) }
        Session.play(wii)
        val playing = wait(180) { Session.stage != Session.Stage.Loading } && Session.stage == Session.Stage.Playing
        check("the Wii test program starts", playing, Session.problem)
        if (playing) {
            delay(3000)
            check("the phone is told it is a Wii game, and aims", wait(10) { PadClient.aims }, PadClient.system)
            check("its screen offers Recenter", shown("Recenter"))
            shot("72-phone-controller-wii")
            // Stand-in sensors: lying flat, then turned to the right; the pointer there follows.
            // From another thread, as the sensors' own: what the phone sends goes over the network.
            suspend fun phoneFeels(type: Int, values: FloatArray) = withContext(Dispatchers.IO) { PadClient.feed(type, values) }
            PadClient.recenter()
            repeat(3) { phoneFeels(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR, turnedRight(0f)); delay(50) }
            delay(800)
            val middle = state().getOrNull(6) ?: 0
            repeat(40) { phoneFeels(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR, turnedRight(12.5f)); delay(30) }
            check("turning the phone moves the Wii pointer there to the right", wait(5) { (state().getOrNull(6) ?: 0) > middle + 4000 }, "$middle to ${state().getOrNull(6)}")
            val reads = state().getOrNull(5) ?: 0
            phoneFeels(android.hardware.Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 0f, 9.81f))
            repeat(30) { phoneFeels(android.hardware.Sensor.TYPE_GYROSCOPE, floatArrayOf(0.6f, 0f, 0f)); delay(30) }
            check("its motion gives Player 1's Remote sensors there, and Dolphin reads them",
                wait(10) { ((state().getOrNull(4) ?: 0) and 1) != 0 && (state().getOrNull(5) ?: 0) > reads }, state())
            PadClient.disconnect()
            check("when it leaves, the Remote tilts with a stick again", wait(10) { ((state().getOrNull(4) ?: 1) and 1) == 0 }, state())
            leave()
        }
        PhonePads.turn(false)

        // This device as Player 1's Remote, with a MotionPlus: from the start, then changed while playing.
        GameSettings.change(wii) { copy(wiiMotionPlus = true, wiiMotion = true, wiiAim = true) }
        Session.play(wii)
        val again = wait(180) { Session.stage != Session.Stage.Loading } && Session.stage == Session.Stage.Playing
        check("the Wii test program starts with MotionPlus and motion", again, Session.problem)
        if (again) {
            delay(3000)
            val nunchuk = com.samgoldsteinm.kestrellab.emulation.WiiController.Nunchuk
            val options = Native.options().toList().chunked(2).associate { it[0] to it[1] }
            check("MotionPlus reaches Dolphin: the Remote + Nunchuk with MotionPlus", options["kestrel_device"] == nunchuk.device(true).toString() &&
                state().getOrNull(0) == nunchuk.device(true), "${options["kestrel_device"]} ${state()}")
            check("Dolphin is told Player 1's Remote moves by sensors", ((state().getOrNull(4) ?: 0) and 1) != 0, state())
            check("aiming with this device: the pointer by finger or aim", options["dolphin_ir_mode"] == "2", options["dolphin_ir_mode"])
            val reads = state().getOrNull(5) ?: 0
            val motion = com.samgoldsteinm.kestrellab.emulation.WiiMotion
            motion.feed(android.hardware.Sensor.TYPE_ACCELEROMETER, floatArrayOf(0f, 0f, 9.81f))
            repeat(20) { motion.feed(android.hardware.Sensor.TYPE_GYROSCOPE, floatArrayOf(0f, 0f, 0.8f)); delay(30) }
            check("a stand-in sensor's readings reach Dolphin", wait(10) { (state().getOrNull(5) ?: 0) > reads }, "$reads to ${state().getOrNull(5)}")
            motion.recenter()
            repeat(3) { motion.feed(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR, turnedRight(0f)) }
            val middle = state().getOrNull(6) ?: 0
            repeat(40) { motion.feed(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR, turnedRight(12.5f)) }
            val aimed = motion.aimed
            check("turned 12.5 degrees right, it aims three quarters across", aimed != null && aimed[0] in 0.72f..0.78f && aimed[1] in 0.45f..0.55f, aimed?.toList())
            check("and the game's pointer moves right", (state().getOrNull(6) ?: 0) > middle + 4000, "$middle to ${state().getOrNull(6)}")
            Session.pause(); delay(1500)
            check("the pause card offers Recenter", shown("Recenter"))
            shot("73-wii-pause-recenter")
            motion.recenter()
            repeat(3) { motion.feed(android.hardware.Sensor.TYPE_GAME_ROTATION_VECTOR, turnedRight(12.5f)) }
            check("Recenter makes where it points the middle", motion.aimed?.let { kotlin.math.abs(it[0] - 0.5f) < 0.03f } == true, motion.aimed?.toList())
            press("Game settings"); delay(1200)
            check("Game settings has the Wii's motion rows", shown("Wii MotionPlus") && shown("Motion · Player 1") && shown("Aim with this device") && shown("Stick gestures"))
            shot("74-wii-motion-settings")
            // Changed as its row changes it (the rows may be below the card's fold on this screen).
            GameSettings.change(wii) { copy(wiiMotionPlus = false) }; delay(1500)
            check("MotionPlus off while playing: Dolphin gets the plain Remote + Nunchuk", wait(10) { state().getOrNull(0) == nunchuk.device(false) }, state())
            GameSettings.change(wii) { copy(wiiGestures = true) }; delay(1500)
            val swung = Native.options().toList().chunked(2).associate { it[0] to it[1] }
            check("stick gestures reach Dolphin", swung["dolphin_swing_modifier"] == "None" && swung["dolphin_ir_mode"] == "2", "${swung["dolphin_swing_modifier"]} ${swung["dolphin_ir_mode"]}")
            GameSettings.change(wii) { copy(wiiMotion = false) }; delay(1500)
            check("motion off: Player 1's Remote tilts with a stick again", wait(10) { ((state().getOrNull(4) ?: 1) and 1) == 0 }, state())
            shot("75-wii-motion-settings-changed")
            leave()
        }
        GameSettings.change(wii) { copy(wiiMotionPlus = false, wiiMotion = false, wiiAim = true, wiiGestures = false) }

        // The 3D mapping: a button of the modern controller, then the console's it should press; sideways, then upright.
        val snes = GameSystem.Snes
        val made = Mappings.add(snes)
        val x = com.samgoldsteinm.kestrellab.ui.consoleButtons(snes).first { it.first == Pad.X }
        for (side in listOf("sideways", "upright")) {
            screen?.requestedOrientation = if (side == "sideways") android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            delay(2500)
            App.open(Page.Mapping(snes.id, made.id)); delay(2000)
            press("3D controllers"); delay(1500)
            check("the 3D mapping shows ($side)", shown("Turn left") && pressStarting("${PadSource.South.label}:"), seen(PadSource.South.label))
            check("a button of the modern controller is chosen ($side)", shown("${PadSource.South.label} presses"), seen("presses"))
            val target = if (side == "sideways") x else com.samgoldsteinm.kestrellab.ui.consoleButtons(snes).first { it.first == Pad.Y }
            press("${target.second} on the ${snes.label} controller")
            check("then the console's: the mapping is changed ($side)", Mappings.find(made.id)?.job(PadSource.South) == target.first, Mappings.find(made.id)?.jobs)
            press("Turn right"); press("Turn right")
            shot(if (side == "sideways") "76-mapping-3d-sideways" else "77-mapping-3d-upright")
            App.back(); delay(800)
        }
        screen?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        Mappings.find(made.id)?.let(Mappings::delete)
        com.samgoldsteinm.kestrellab.emulation.WiiMotion.DeviceSensors.standIn = false
        delay(1500)
    }

    // ---- The features part: what the pause menu, the shortcuts and the game's page do, driven and checked ----------------

    private const val NEXT = "selftest-next.txt"

    /** The window each node of the last nodes() is in: a dialog's or a menu's is its own, apart from the app's. */
    private val owners = java.util.IdentityHashMap<androidx.compose.ui.semantics.SemanticsNode, android.view.View>()

    /** Every window the app shows: its own first, then the dialogs and menus over it, as Android lists them. */
    private fun windows(): List<android.view.View> {
        val main = screen?.window?.decorView
        val all = runCatching { android.view.inspector.WindowInspector.getGlobalWindowViews() }.getOrDefault(emptyList())
            .filter { it !== main && it.isAttachedToWindow && it.isShown }
        return listOfNotNull(main) + all
    }

    /** Every node of what Compose shows in the app's windows, dialogs' own included, the way the test tools see it. */
    private fun nodes(): List<androidx.compose.ui.semantics.SemanticsNode> {
        val found = mutableListOf<androidx.compose.ui.semantics.SemanticsNode>()
        owners.clear()
        for (root in windows()) {
            fun add(node: androidx.compose.ui.semantics.SemanticsNode) { found += node; owners[node] = root; node.children.forEach(::add) }
            fun walk(view: android.view.View) {
                if (view is androidx.compose.ui.node.RootForTest) add(view.semanticsOwner.unmergedRootSemanticsNode)
                if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(root)
        }
        return found
    }

    /** A node's words: its text and what it says to a screen reader. */
    private fun wordsOf(node: androidx.compose.ui.semantics.SemanticsNode): List<String> =
        node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription).orEmpty()

    /** Whether some words on screen hold `text`. */
    private fun shown(text: String) = nodes().any { node -> wordsOf(node).any { text in it } }

    /** The first words on screen that hold `text`, to say what was seen. */
    private fun seen(text: String) = nodes().flatMap(::wordsOf).firstOrNull { text in it }

    /** A finger on what shows exactly these words (a button's label or icon); false when nothing does. */
    private suspend fun press(label: String): Boolean {
        val node = nodes().lastOrNull { node -> wordsOf(node).any { it == label } } ?: return false
        val box = node.boundsInWindow
        if (box.width <= 0f || box.height <= 0f) return false
        // Into the window it is in: a dialog's own, or the app's.
        val view = owners[node] ?: screen?.window?.decorView ?: return false
        val began = android.os.SystemClock.uptimeMillis()
        for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
            val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, box.center.x, box.center.y, 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
            delay(60)
        }
        delay(700)
        return true
    }

    /** The game's picture as it is on the screen (the surface it is drawn on), or null. */
    private suspend fun onScreen(): android.graphics.Bitmap? {
        var surface: android.view.SurfaceView? = null
        fun walk(view: android.view.View) {
            if (view is android.view.SurfaceView && view.width > 0) surface = view
            if (view is android.view.ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        screen?.window?.decorView?.let(::walk)
        val view = surface ?: return null
        val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
        val done = kotlinx.coroutines.CompletableDeferred<Int>()
        android.view.PixelCopy.request(view, bitmap, { done.complete(it) }, android.os.Handler(android.os.Looper.getMainLooper()))
        return if (kotlinx.coroutines.withTimeoutOrNull(5000) { done.await() } == android.view.PixelCopy.SUCCESS) bitmap else null
    }

    /** The average colour of a small square of a picture, as 0xRRGGBB; 0 outside it. */
    private fun colourAt(picture: android.graphics.Bitmap, x: Float, y: Float): Int {
        var r = 0; var g = 0; var b = 0; var n = 0
        for (dx in -3..3) for (dy in -3..3) {
            val px = x.toInt() + dx; val py = y.toInt() + dy
            if (px !in 0 until picture.width || py !in 0 until picture.height) continue
            val c = picture.getPixel(px, py)
            r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255; n++
        }
        return if (n == 0) 0 else ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
    }

    /** Where the host put the game's picture on the surface, in pixels: left, top, width, height. */
    private fun placed(): FloatArray? {
        val a = Native.onPicture(0f, 0f) ?: return null
        val b = Native.onPicture(1f, 1f) ?: return null
        val w = 1f / (b[0] - a[0])
        val h = 1f / (b[1] - a[1])
        return floatArrayOf(-a[0] * w, -a[1] * h, w, h)
    }

    /** The NES test program's frame counter ($0010-$0011), from the console's memory. */
    private fun counter(): Int? {
        val memory = Native.memoryPiece(0, 1) ?: return null
        if (memory.size < 0x400) return null
        return (memory[0x10].toInt() and 255) or ((memory[0x11].toInt() and 255) shl 8)
    }

    private fun ram(at: Int): Int? = Native.memoryPiece(0, 1)?.getOrNull(at)?.toInt()?.and(255)

    private fun green(colour: Int) = ((colour shr 8) and 255) > 120 && (colour shr 16) < 120 && (colour and 255) < 120

    /** The test games, put in the library when this part runs on its own on a fresh install. */
    private suspend fun library() {
        if (Library.games.any { it.fileName == "selftest.nes" }) return
        TestFolder.fill()
        Library.addFolder(DocumentsContract.buildTreeDocumentUri("${KestrelApp.context.packageName}.test", "root"))
        wait(90) { Library.games.size >= TestFolder.expected && Library.progress == null }
        check("the test games are in the library", Library.games.any { it.fileName == "selftest.nes" }, Library.games.size)
    }

    /**
     * The features part ("features"): timeline and auto saves, cheats, the shortcuts strip, Pass Player 1, Adjust picture
     * and ambient glow on the NES test program; then save export, Switch disc, the DS's layouts, the performance profile and
     * widescreen; then a game that stops making pictures, ended from its card, which starts the app again ("features-after").
     */
    /**
     * Small finishing touches the iPhone has: the Wii shelf's Open Mii Channel, a game's menu with Game settings and Core,
     * the seats in the controller layout, a game page's Achievements, Add BIOS… and Controls, the language of Wii U and Vita
     * games, the 3DS's motion switch, touch controls as Player 1, names and covers in the list before adding, and a CHD's
     * first sectors. Nothing here plays a game.
     */
    private suspend fun finishing() {
        library()
        App.useGrid(false)
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there", false)

        // A popup or dialog is a window of its own, whose words nodes() doesn't reach: Compose names every root it makes.
        val roots = mutableListOf<androidx.compose.ui.platform.ViewRootForTest>()
        val before = androidx.compose.ui.platform.ViewRootForTest.onViewCreatedCallback
        androidx.compose.ui.platform.ViewRootForTest.onViewCreatedCallback = { before?.invoke(it); roots += it }
        fun popupShows(text: String) = roots.filter { it.view.isAttachedToWindow }.any { root ->
            mutableListOf<androidx.compose.ui.semantics.SemanticsNode>().also { all ->
                fun add(node: androidx.compose.ui.semantics.SemanticsNode) { all += node; node.children.forEach(::add) }
                add(root.semanticsOwner.unmergedRootSemanticsNode)
            }.any { node -> wordsOf(node).any { text in it } }
        }
        /** Scrolls until something with these words is on the screen, away from its edges. */
        suspend fun reach(label: String): Boolean {
            repeat(8) {
                val node = nodes().lastOrNull { node -> wordsOf(node).any { it == label } } ?: return false
                val height = screen?.window?.decorView?.height ?: return false
                val y = node.boundsInWindow.center.y
                if (y in 120f..height - 120f) return true
                // Scrolled by the list holding it, as a screen reader scrolls it.
                var holder: androidx.compose.ui.semantics.SemanticsNode? = node.parent
                while (holder != null && holder.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) == null) holder = holder.parent
                val scroll = holder?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsActions.ScrollBy)?.action ?: return false
                scroll(0f, y - height / 2f); delay(900)
            }
            return false
        }
        /** Presses something through what it tells a screen reader it does, wherever it is on the page. */
        suspend fun activate(label: String): Boolean {
            var node: androidx.compose.ui.semantics.SemanticsNode? = nodes().lastOrNull { node -> wordsOf(node).any { it == label } } ?: return false
            while (node != null && node.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) == null) node = node.parent
            val click = node?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick)?.action ?: return false
            click(); delay(1200)
            return true
        }
        /** A finger held on the first game on the screen whose name shows, long enough for its menu. What it held, or null. */
        suspend fun hold(): String? {
            val view = screen?.window?.decorView ?: return null
            val titles = Library.games.map { it.title }.toSet()
            val node = nodes().firstOrNull { node -> wordsOf(node).any { it in titles } && node.boundsInWindow.center.let { it.y in 120f..view.height - 120f && it.x in 40f..view.width - 40f } }
                ?: return null
            val box = node.boundsInWindow
            val began = android.os.SystemClock.uptimeMillis()
            fun send(action: Int) {
                val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, box.center.x, box.center.y, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                view.dispatchTouchEvent(event)
                event.recycle()
            }
            send(android.view.MotionEvent.ACTION_DOWN); delay(1200); send(android.view.MotionEvent.ACTION_UP)
            delay(900)
            return wordsOf(node).first { it in titles }
        }
        try {
            // The Mii Channel, from a Wii system backup: only its title's files matter here, and only to show the button.
            val nand = com.samgoldsteinm.kestrellab.library.WiiNand
            val tmd = nand.miiChannelTmd()
            val ticket = File(nand.root, "ticket/00010002/48414341.tik")
            val hadMii = withContext(Dispatchers.IO) { nand.miiChannelInstalled() }
            if (!hadMii) withContext(Dispatchers.IO) { tmd.parentFile?.mkdirs(); tmd.writeBytes(ByteArray(0x208)); ticket.parentFile?.mkdirs(); ticket.writeBytes(ByteArray(0x2A4)) }
            com.samgoldsteinm.kestrellab.ui.WiiImport.changes++
            com.samgoldsteinm.kestrellab.ui.HomeState.open?.choose(GameSystem.Wii)
            delay(2500)
            check("the Wii shelf offers Open Mii Channel once the Wii's backup has it", wait(8) { shown("Open Mii Channel") }, seen("Mii"))
            shot("90-wii-shelf-mii")
            if (!hadMii) withContext(Dispatchers.IO) { tmd.delete(); ticket.delete() }
            com.samgoldsteinm.kestrellab.ui.WiiImport.changes++
            delay(1500)
            check("and not without it", hadMii || !shown("Open Mii Channel"))
            com.samgoldsteinm.kestrellab.ui.HomeState.open?.choose(GameSystem.Nes)
            delay(1500)

            com.samgoldsteinm.kestrellab.ui.HomeState.open?.choose(null)
            delay(1500)

            // The controller layout's top bar says who is Player 1, 2 and so on.
            Pads.phoneJoined(-901); Pads.phoneJoined(-902)
            App.useGrid(true); delay(3000)
            check("the controller layout shows the seats", wait(8) { shown("P1") && shown("P2") }, seen("P"))
            shot("92-grid-seats")
            // Holding a game there (A held, or a finger): Game settings and Core are in its menu.
            val held = hold()
            check("holding a game in the controller layout gives Game settings and Core", held != null && wait(5) { popupShows("Game settings") && popupShows("Core…") }, held)
            shot("92-grid-game-menu")
            App.useGrid(false)

            // Touch as Player 1: the controllers move up a seat while a game has it, and back after.
            check("before, the first controller is Player 1", Pads.seats().map { it.player } == listOf(1, 2), Pads.seats().map { it.player })
            Pads.touchFirst(true)
            check("with touch as Player 1 the controllers are Players 2 and 3", Pads.seats().map { it.player } == listOf(2, 3), Pads.seats().map { it.player })
            Pads.phoneJoined(-903)
            check("and one that joins then is Player 4", Pads.seats().map { it.player } == listOf(2, 3, 4), Pads.seats().map { it.player })
            Pads.touchFirst(false)
            check("and they move back after", Pads.seats().map { it.player } == listOf(1, 2, 3), Pads.seats().map { it.player })
            listOf(-901, -902, -903).forEach(Pads::phoneLeft)
            val touchOne = com.samgoldsteinm.kestrellab.emulation.TouchPlayerOne
            check("it is offered for consoles with several players' controls, not handhelds", touchOne.offered(GameSystem.Nes) && touchOne.offered(GameSystem.Ps2) &&
                !touchOne.offered(GameSystem.GameBoyAdvance) && !touchOne.offered(GameSystem.Ds))
            App.open(Page.GameSettings(nes.id)); delay(2000)
            check("a game's settings have Touch controls for Player 1", wait(5) { shown("Touch controls for Player 1") }, seen("Touch"))
            touchOne.set(nes, true)
            check("and keep it for that game", touchOne.on(nes))
            touchOne.set(nes, false)
            App.back(); delay(700)

            // A game page: Controls in one menu, and Achievements once the game was played signed in.
            val records = com.samgoldsteinm.kestrellab.emulation.AchievementRecords
            withContext(Dispatchers.IO) {
                records.save(nes.id, records.write("Kestrel Self Test\n5\t10\t1\tFirst steps\tStart the game\t\t\n6\t25\t0\tCollector\tFind every star\t\t3/10\n",
                    "12\t1\tFastest lap\tBeat the clock\n"))
            }
            records.changed++
            App.open(Page.GameDetails(nes.id)); delay(2500)
            check("the game page has Controls", wait(5) { shown("Controls") }, seen("Controls"))
            check("and Achievements, with how many are unlocked", wait(5) { shown("1 of 2 unlocked") }, seen("unlocked"))
            shot("93-game-page-tiles")
            check("Controls opens its menu", (reach("Controls").also { say("Controls scrolled to: $it") } && press("Controls") || activate("Controls")) && wait(5) { popupShows("Controller profiles…") && popupShows("Touch controls…") }, roots.size)
            shot("94-game-page-controls")
            App.back(); delay(400)
            App.open(Page.GameDetails(nes.id)); delay(2000)
            check("Achievements opens the game's list", (reach("Achievements") && press("Achievements") || activate("Achievements")) && wait(5) { shown("First steps") && shown("Collector") }, seen("First"))
            shot("95-game-achievements")
            check("and its leaderboards", (press("Leaderboards") || activate("Leaderboards")) && wait(5) { shown("Fastest lap") }, seen("Fastest"))
            App.back(); delay(400)
            App.back(); delay(400)
            records.forget(nes.id)
            App.open(Page.GameDetails(nes.id)); delay(2000)
            check("a game never played signed in has no Achievements button", !shown(" of 2 unlocked"))
            App.back(); delay(700)

            // Add BIOS… before Play, on a game whose console waits for the player's own file.
            val waiting = Library.games.firstOrNull { game ->
                game.system in setOf(GameSystem.Saturn, GameSystem.NeoGeo, GameSystem.SegaCd, GameSystem.Ps1) &&
                    withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.ui.missingBeforePlay(game) } != null
            }
            if (waiting == null) say("no test game waits for a system file here: Add BIOS… not shown")
            else {
                App.open(Page.GameDetails(waiting.id)); delay(2500)
                check("a game that needs its console's file says so before Play, with Add BIOS…", wait(5) { shown("Add BIOS…") && shown("Needs a file from your own console") }, waiting.system.label)
                shot("96-game-page-add-bios")
                App.back(); delay(700)
            }
            check("a game that needs nothing has no notice", withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.ui.missingBeforePlay(nes) } == null)

            // The language Wii U and Vita games are started in, through our patches to their emulators.
            check("Wii U games can be started in another language", GameLanguage.choices(GameSystem.WiiU).size == 6 &&
                GameLanguage.options(GameSystem.WiiU, GameLanguage.French) == mapOf("cemu_language" to "2"), GameLanguage.options(GameSystem.WiiU, GameLanguage.French))
            check("and Vita games", GameLanguage.choices(GameSystem.Vita).size == 6 &&
                GameLanguage.options(GameSystem.Vita, GameLanguage.Spanish) == mapOf("vita3k_language" to "3"), GameLanguage.options(GameSystem.Vita, GameLanguage.Spanish))

            // The 3DS's motion: the pause menu's switch, kept; this emulator has no controller with sensors, so it is this device.
            val motion = com.samgoldsteinm.kestrellab.emulation.Motion
            val wasOn = motion.enabled
            motion.enabled = true
            check("3DS motion comes from this device when Player 1's controller has no sensors", motion.describe() == "This device", motion.describe())
            motion.enabled = false
            check("and can be turned off", motion.describe() == "Off")
            motion.enabled = wasOn

            // A CD kept as a CHD: its first sector tells a Sega CD from a Saturn.
            val chds = File(KestrelApp.context.filesDir, "selftest-chd").apply { deleteRecursively(); mkdirs() }
            for ((name, header, system) in listOf(Triple("Kestrel Saturn.chd", "SEGA SEGASATURN ", GameSystem.Saturn), Triple("Kestrel Sega CD.chd", "SEGADISCSYSTEM  ", GameSystem.SegaCd))) {
                val file = File(chds, name)
                withContext(Dispatchers.IO) { file.writeBytes(cdChd(header)) }
                val kind = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.library.Discs.identify(Uri.fromFile(file), name, "") }
                check("a CHD's first sector says it is a ${system.label} disc", (kind as? com.samgoldsteinm.kestrellab.library.Discs.Plays)?.system == system, kind)
            }
            val sectors = withContext(Dispatchers.IO) {
                ParcelFileDescriptor.open(File(chds, "Kestrel Saturn.chd"), ParcelFileDescriptor.MODE_READ_ONLY).use { Native.chdSectors(it.fd, 0, 64) }
            }
            check("and its sectors come out whole", sectors?.size == 64 * 2352 && String(sectors, 16, 15, Charsets.ISO_8859_1) == "SEGA SEGASATURN", sectors?.size)
            chds.deleteRecursively()

            // The list before adding: each game with its cover or its console's colours, and a name of the player's own.
            val folder = File(KestrelApp.context.filesDir, "selftest-review").apply { deleteRecursively(); mkdirs() }
            val picked = File(folder, "Review Kestrel.nes")
            withContext(Dispatchers.IO) { picked.writeBytes(Library.read(nes) + ByteArray(16) { 3 }) }
            com.samgoldsteinm.kestrellab.library.AddFiles.pending = listOf(Uri.fromFile(picked))
            App.open(Page.AddFiles)
            check("the list before adding shows the game", wait(20) { shown("Nothing is added until you press Add") && shown("Review Kestrel") }, seen("Review"))
            shot("97-review-list")
            check("and its name can be changed there", press("Review Kestrel") && wait(5) { shown("Change its name…") } && press("Change its name…") &&
                wait(5) { popupShows("Name this game") }, seen("Change"))
            shot("98-review-rename")
            App.back(); delay(1500)
            val review = com.samgoldsteinm.kestrellab.library.AddFiles.scan(listOf(Uri.fromFile(picked)), null)
            val item = review.games.firstOrNull()
            if (item == null) check("the review finds the game", false, review.left)
            else {
                com.samgoldsteinm.kestrellab.library.AddFiles.commit(review, mapOf(item to GameSystem.Nes), emptyMap(), titles = mapOf(item to "Comet Run"))
                val added = Library.games.firstOrNull { it.fileName == "Review Kestrel.nes" }
                check("a name given in the list is the game's name", added?.title == "Comet Run", added?.title)
                added?.let { Library.remove(it.id) }
            }
            folder.deleteRecursively()
        } finally {
            androidx.compose.ui.platform.ViewRootForTest.onViewCreatedCallback = before
            App.useGrid(false)
        }
    }

    /** An uncompressed CHD (version 5) of a 64-sector CD whose first sector's data starts with `header`, as chdman lays out frames. */
    private fun cdChd(header: String): ByteArray {
        val frame = 2448
        val hunkBytes = 8 * frame
        val hunks = 8
        val out = java.nio.ByteBuffer.allocate((hunks + 1) * hunkBytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        out.put("MComprHD".toByteArray()).putInt(124).putInt(5).putInt(0).putInt(0).putInt(0).putInt(0)
        out.putLong(hunks.toLong() * hunkBytes).putLong(124).putLong(0).putInt(hunkBytes).putInt(frame)
        out.position(124)
        for (i in 0 until hunks) out.putInt(i + 1)
        val first = hunkBytes
        out.position(first)
        out.put(byteArrayOf(0) + ByteArray(10) { -1 } + byteArrayOf(0, 0, 2, 0, 1))
        out.put(header.toByteArray(Charsets.ISO_8859_1))
        return out.array()
    }

    // ---- The access part: menus and accessibility, as on the iPhone ------------------------------------------------------

    /** Compose's next frames, drawn. */
    private suspend fun frames(count: Int) = withContext(androidx.compose.ui.platform.AndroidUiDispatcher.Main) {
        repeat(count) { androidx.compose.runtime.withFrameNanos { } }
    }

    /** What can be pressed but says nothing to TalkBack: no words of its own or under it. Each as where it is on the screen. */
    private fun unlabeled(): List<String> {
        val all = nodes()
        fun words(n: androidx.compose.ui.semantics.SemanticsNode): Boolean = wordsOf(n).any { it.isNotBlank() } ||
            n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.StateDescription)?.isNotBlank() == true || n.children.any(::words)
        return all.filter { node ->
            node.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) && node.boundsInWindow.width > 0f && node.boundsInWindow.height > 0f && !words(node)
        }.map { node -> node.boundsInWindow.let { "at ${it.left.toInt()},${it.top.toInt()} ${it.width.toInt()}x${it.height.toInt()}" } }
    }

    /** Where the words `text` are on the screen, or null. */
    private fun place(text: String) = nodes().lastOrNull { node -> wordsOf(node).any { it == text } }?.boundsInWindow

    private suspend fun home() {
        App.quickMenu = false
        while (App.pages.isNotEmpty()) App.back()
        delay(1200)
    }

    /**
     * The access part ("access"): menu sounds (made here, quiet to begin with, only for a controller or a remote, none at
     * level 0), Remove animations on and off (pages change at once, the cards stand flat), what TalkBack is told on the main
     * screens and in a game (every button with words, games by title and console, the pause card named), the pause card in
     * one column with large text, and the words of a dialog, which is a window of its own. No TalkBack is running here: it
     * reads what TalkBack would be given.
     */
    private suspend fun access() {
        library()
        App.controller = false
        App.useGrid(false)
        val keptLevel = Prefs.soundLevel
        val keptStill = Prefs.removeAnimations
        val sounds = com.samgoldsteinm.kestrellab.music.MenuSounds
        home()

        // Menu sounds: ours, short, and played for a controller's moves in the menus.
        check("menu sounds start quiet, as on the iPhone (40%)", Prefs.soundLevel == 0.4f, Prefs.soundLevel)
        val blip = sounds.samples(com.samgoldsteinm.kestrellab.music.MenuSounds.Cue.Move)
        val loudest = blip.maxOf { kotlin.math.abs(it.toInt()) }
        check("a move's click is made here: short, soft, fading to nothing", blip.size in 1000..4000 && loudest in 3000..9000 &&
            blip.takeLast(20).all { kotlin.math.abs(it.toInt()) < 40 }, "${blip.size} samples, peak $loudest")
        val audio = KestrelApp.context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        Prefs.soundLevel = 0.4f
        var count = sounds.played
        remote(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        check("a controller's move in the menus clicks", sounds.played > count && sounds.last == com.samgoldsteinm.kestrellab.music.MenuSounds.Cue.Move,
            "played ${sounds.played - count}, ${sounds.last}, ringer ${audio.ringerMode}")
        App.open(Page.Help); delay(1200)
        count = sounds.played
        remote(android.view.KeyEvent.KEYCODE_BUTTON_B)
        check("and Back clicks lower, going back", sounds.played > count && sounds.last == com.samgoldsteinm.kestrellab.music.MenuSounds.Cue.Back &&
            wait(3) { App.pages.isEmpty() }, "${sounds.last}, ${App.pages}")
        Prefs.soundLevel = 0f
        count = sounds.played
        remote(android.view.KeyEvent.KEYCODE_DPAD_UP)
        check("at level 0 the menus are silent", sounds.played == count, sounds.played - count)
        Prefs.soundLevel = 0.4f
        App.controller = false
        App.quickMenu = true; delay(1500)
        check("the quick menu has the sounds level", shown("Sounds"), seen("Sound"))
        shot("a1-quick-menu-sounds")
        App.quickMenu = false; delay(800)

        // Settings: the menu sounds level and Remove animations, under Display.
        Prefs.settingsPart = com.samgoldsteinm.kestrellab.ui.SettingsPart.Display
        App.open(Page.Settings); delay(1500)
        check("Settings has Menu sounds and Remove animations", shown("Menu sounds") && shown("Remove animations"), seen("animations"))
        swipe(0.4f); delay(800)
        shot("a2-settings-sounds-and-animations")
        // A dialog is a window of its own: its words are read there too, and a press reaches it.
        check("a choice's dialog shows its words (read from the dialog's own window)",
            press("Picture with touch buttons") && wait(5) { shown("Stretch") && shown("pulled out of shape") }, seen("pulled"))
        shot("a3-dialog-words")
        check("and a press inside the dialog closes it", press("Cancel") && wait(5) { !shown("pulled out of shape") }, seen("pulled"))
        swipe(-0.4f); delay(800)

        // Android's own Remove animations: the emulator starts with it on (its animator scale at 0), and Kestrel Lab follows it.
        val motion = com.samgoldsteinm.kestrellab.ui.Motion
        Prefs.removeAnimations = false; delay(300)
        val systemAtStart = android.provider.Settings.Global.getFloat(KestrelApp.context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        check("Kestrel Lab reads Android's Remove animations", motion.systemStill == (systemAtStart == 0f), "scale $systemAtStart")
        say("ANIM 1"); delay(3000)
        check("and follows it as it is turned off", wait(5) { !motion.systemStill && !motion.still }, motion.systemStill)
        App.open(Page.Help); frames(2)
        val both = shown("Remove animations")
        delay(1200)
        check("with animations, a new page fades in over the last", both && !shown("Remove animations"), both)
        App.back(); delay(1200)
        run {
            check("Remove animations is a switch TalkBack hears as off", switchState("Remove animations") == androidx.compose.ui.state.ToggleableState.Off, switchState("Remove animations"))
            press("Remove animations"); delay(500)
            check("pressing it turns it on", Prefs.removeAnimations && com.samgoldsteinm.kestrellab.ui.Motion.still, Prefs.removeAnimations)
            check("and TalkBack hears it as on", switchState("Remove animations") == androidx.compose.ui.state.ToggleableState.On, switchState("Remove animations"))
        }
        App.open(Page.Help); frames(4); delay(100)
        check("with it on, a new page is there at once", !shown("Remove animations"), seen("animations"))
        check("and animations become changes at once", com.samgoldsteinm.kestrellab.ui.moving(androidx.compose.animation.core.tween<Float>(300)) is androidx.compose.animation.core.SnapSpec<*>)
        home()
        Prefs.deck = com.samgoldsteinm.kestrellab.ui.DeckStyle.Spotlight
        delay(1500)
        shot("a4-home-animations-removed")
        Prefs.removeAnimations = false; delay(1500)
        shot("a4-home-animations-on")
        say("ANIM 0"); delay(3000)
        check("and Android's Remove animations turned on again removes them", wait(5) { motion.systemStill && motion.still }, motion.systemStill)

        // TalkBack: every button on the main screens says something; games by their title and console.
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there", false)
        home()
        check("home: every button has words for TalkBack", unlabeled().isEmpty(), unlabeled())
        val told = Library.games.map { "${it.title}, ${it.system.label}" }.toSet()
        fun gamesTold() = nodes().count { node -> wordsOf(node).any { it in told } }
        check("home: games are told by their title and console", gamesTold() >= 3, gamesTold())
        Prefs.hideNames = true; delay(1000)
        check("with names hidden, covers still tell TalkBack the game", gamesTold() >= 3, gamesTold())
        check("and every button still has words", unlabeled().isEmpty(), unlabeled())
        shot("a5-home-names-hidden")
        Prefs.hideNames = false
        App.useGrid(true); delay(2500)
        check("console grid: every button has words", unlabeled().isEmpty(), unlabeled())
        check("console grid: games by title and console", nodes().any { node -> wordsOf(node).any { it.endsWith(", ${nes.system.label}") } }, seen(", "))
        shot("a6-console-grid")
        App.useGrid(false); delay(1000)
        App.quickMenu = true; delay(1200)
        check("quick menu: every control has words (the theme colours too)", unlabeled().isEmpty() && shown("Neon theme"), unlabeled())
        App.quickMenu = false; delay(800)
        for (part in com.samgoldsteinm.kestrellab.ui.SettingsPart.entries) {
            Prefs.settingsPart = part
            App.open(Page.Settings); delay(1200)
            check("Settings, ${part.name}: every control has words", unlabeled().isEmpty(), unlabeled())
            App.back(); delay(600)
        }
        App.open(Page.GameDetails(nes.id)); delay(1800)
        check("a game's page: every control has words", unlabeled().isEmpty(), unlabeled())
        shot("a7-game-page")
        App.back(); delay(800)

        // In a game: the picture is named, the menu button says Menu, the pause card is a named pane.
        Session.play(nes)
        check("the NES test program plays", wait(30) { Session.stage == Session.Stage.Playing }, Session.stage)
        delay(1500)
        check("the game's picture tells TalkBack what is playing", shown("${nes.title}, ${nes.system.label}, playing"), seen("playing"))
        check("in a game, every button has words", unlabeled().isEmpty(), unlabeled())
        Session.pause(); delay(1200)
        check("the pause card is a pane TalkBack announces as Paused",
            nodes().any { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.PaneTitle) == "Paused" })
        check("the pause card: every button has words", unlabeled().isEmpty(), unlabeled())
        check("its Game sound slider is named", nodes().any { node -> wordsOf(node).contains("Game sound") &&
            node.config.contains(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo) })
        val resume = place("Resume")
        val controls = place("Game controls")
        check("sideways on a tablet the pause card has two columns", resume != null && controls != null && controls.left > resume.right, "$resume / $controls")
        shot("a8-pause-card")
        // Large text: Android's font size at 150%. The card becomes one column, as on the iPhone.
        say("FONT 1.5"); delay(4000)
        try {
            check("the font size is larger here", (screen?.resources?.configuration?.fontScale ?: 1f) >= 1.3f, screen?.resources?.configuration?.fontScale)
            val resumeLarge = place("Resume")
            val controlsLarge = place("Game controls")
            check("with large text the pause card is one column", resumeLarge != null && controlsLarge != null && controlsLarge.top > resumeLarge.bottom &&
                controlsLarge.left < resumeLarge.right, "$resumeLarge / $controlsLarge")
            shot("a9-pause-card-large-text")
        } finally {
            say("FONT 1.0"); delay(4000)
        }
        Session.resume(); delay(500)
        leave()
        Prefs.soundLevel = keptLevel
        Prefs.removeAnimations = keptStill
        home()
    }

    /** The on or off TalkBack hears for the switch row with these words, or null. */
    private fun switchState(title: String): androidx.compose.ui.state.ToggleableState? {
        val all = nodes()
        fun holds(n: androidx.compose.ui.semantics.SemanticsNode): Boolean = wordsOf(n).contains(title) || n.children.any(::holds)
        return all.lastOrNull { it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState) && holds(it) }
            ?.config?.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState)
    }

    private suspend fun features() {
        library()
        App.open(Page.Welcome); delay(1500)
        check("the welcome tour opens on its first page", wait(8) { shown("Welcome to Kestrel Lab") }, seen("Welcome"))
        shot("60-welcome"); App.back(); delay(700)
        App.open(Page.AddingGames); delay(1500)
        check("Adding games explains the three ways", wait(8) { shown("Add the games you own in one of three ways") }, seen("Add the games"))
        App.back(); delay(700)
        // Full view sideways here, where there is time for it; upright it is in the phone part.
        fullView("wide")
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there", false)
        nesFeatures(nes)
        exports(nes)
        discs()
        layouts()
        profiles()
        communityOnline()
        experimental()
        ps2AndLabs()
        stall(nes)
    }

    /**
     * The PS2's own options and Kestrel Labs: a PS2 game's EE and GS rows and the options they become, its HD texture pack
     * (made up here: pictures of ours, under its serial) and where ARMSX2 reads it, its memory card from an iPhone backup
     * and in a backup made here; then the Labs page, and rewind on a console whose states are large (the Jaguar, which this
     * emulator can play), off until Labs turns it on. ARMSX2 itself can't run here, so what it does with them isn't seen.
     */
    private suspend fun ps2AndLabs() {
        val context = KestrelApp.context
        val ps2 = Library.games.firstOrNull { it.system == GameSystem.Ps2 && it.fileName.startsWith("selftest") }
            ?: return check("the PS2 test disc is there", false, Library.games.filter { it.system == GameSystem.Ps2 }.map { it.fileName })
        val packs = com.samgoldsteinm.kestrellab.emulation.TexturePacks
        val before = GameSettings[ps2]
        App.open(Page.GameSettings(ps2.id)); delay(2000)
        check("a PS2 game's settings have EE floating point and GS packet queue", shown("EE floating point") && shown("GS packet queue") && shown("Default (Native)") &&
            shown("Default (Ordinary)"), seen("floating"))
        swipe(0.45f); delay(1000); shot("96-ps2-game-settings")
        // After the list has stopped moving: a tap on a list still gliding only stops it.
        check("choosing one lists the iPhone's choices", press("GS packet queue") && wait(5) { shown("Park") && shown("Spin") }, seen("Park"))
        shot("96-ps2-gs-packet-queue")
        App.back(); delay(700); App.back(); delay(700)
        val chose = com.samgoldsteinm.kestrellab.emulation.GameChoices(ps2EeFloat = com.samgoldsteinm.kestrellab.emulation.Ps2EeFloat.Exact,
            ps2GsQueue = com.samgoldsteinm.kestrellab.emulation.Ps2GsQueue.Park, hdTextures = true)
        GameSettings.change(ps2) { chose }
        val kept = com.samgoldsteinm.kestrellab.emulation.GameChoices.read(org.json.JSONObject(GameSettings[ps2].write().toString()))
        check("they are kept", kept.ps2EeFloat == chose.ps2EeFloat && kept.ps2GsQueue == chose.ps2GsQueue, kept.write())
        val options = GameSettings[ps2].patches(GameSystem.Ps2) + packs.options(GameSystem.Ps2, GameSettings[ps2].hdTextures)
        check("and become ARMSX2's options as the game starts", options["armsx2_ee_fpu"] == "Exact" && options["armsx2_gs_queue_mode"] == "Park" &&
            options["armsx2_texture_replacements"] == "enabled", options)
        GameSettings.change(ps2) { com.samgoldsteinm.kestrellab.emulation.GameChoices() }
        val usual = GameSettings[ps2].patches(GameSystem.Ps2) + packs.options(GameSystem.Ps2, false)
        check("left alone, the emulator's own: Native, Ordinary, no packs", usual["armsx2_ee_fpu"] == "Native" && usual["armsx2_gs_queue_mode"] == "Ordinary" &&
            usual["armsx2_texture_replacements"] == "disabled", usual)
        check("other consoles are told none of them", GameSettings[ps2].patches(GameSystem.GameCube).keys.none { it.startsWith("armsx2") })
        GameSettings.change(ps2) { before }

        // A texture pack of our own, under the serial in our disc's SYSTEM.CNF (KEST_000.01), as PCSX2 names its folders.
        val id = withContext(Dispatchers.IO) { packs.gameId(ps2) }
        check("a PS2 game's pack is named with its serial", id == "KEST-00001", id)
        val picture = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLUE) }
        val png = java.io.ByteArrayOutputStream().also { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val pack = file("ps2-pack.zip", zip("My PS2 pack/KEST-00001/replacements/0123456789abcdef-00004a14.png" to png,
            "My PS2 pack/KEST-00001/dumps/fedcba9876543210-00004a14.png" to png, "My PS2 pack/read me.txt" to "ours".toByteArray()))
        val added = runCatching { withContext(Dispatchers.IO) { packs.install(ps2, com.samgoldsteinm.kestrellab.emulation.TexturePacks.Zip(pack), id) } }
        check("it is added under the serial, in replacements, without the dumps", added.getOrNull()?.let { it.id == "KEST-00001" && it.files == 1 } == true &&
            File(packs.root, "PlayStation 2/KEST-00001/replacements/0123456789abcdef-00004a14.png").isFile, added.exceptionOrNull()?.message ?: added.getOrNull()?.files)
        val emulator = File(context.cacheDir, "selftest-ps2-system").apply { deleteRecursively(); mkdirs() }
        // ARMSX2 makes its textures folder with a .nomedia in it: that one still becomes the link.
        File(emulator, "pcsx2/textures").mkdirs(); File(emulator, "pcsx2/textures/.nomedia").writeBytes(ByteArray(0))
        withContext(Dispatchers.IO) { packs.link(GameSystem.Ps2, File(context.cacheDir, "selftest-ps2-saves"), emulator) }
        check("ARMSX2's textures folder is a link to Texture Packs › PlayStation 2",
            runCatching { android.system.Os.readlink(File(emulator, "pcsx2/textures").path) }.getOrNull() == File(packs.root, "PlayStation 2").path &&
                File(emulator, "pcsx2/textures/KEST-00001/replacements/0123456789abcdef-00004a14.png").isFile)
        App.open(Page.GameDetails(ps2.id)); delay(2000)
        check("the game page shows the pack", shown("Installed in KEST-00001") && shown("Packs made for PCSX2"), seen("Installed"))
        swipe(0.5f); shot("97-ps2-texture-pack")
        App.back(); delay(700)
        App.open(Page.AddingGames); delay(1500)
        check("Adding games names the PS2 among the consoles that take packs", shown("Nintendo 64 and PS2") && shown("SLUS-20946"), seen("texture"))
        repeat(4) { swipe(0.6f) }; shot("97-adding-games-texture-packs")
        App.back(); delay(700)
        withContext(Dispatchers.IO) { packs.remove(ps2, id); emulator.deleteRecursively() }

        // A memory card of the game's own, from an iPhone backup (its GameSystems/<game>/pcsx2/memcards), and back.
        val card = File(context.filesDir, "Saves/${ps2.id}/Mcd001.ps2")
        val ours = "Sony PS2 Memory Card Format 1.2.0.0".toByteArray() + ByteArray(4096) { (it * 3).toByte() }
        val shared = "Sony PS2 Memory Card Format 1.2.0.0".toByteArray() + ByteArray(4096) { (it * 11).toByte() }
        val there = java.util.UUID.randomUUID().toString().uppercase()
        val manifest = """{"created":"2026-12-16T10:00:00Z","games":[{"id":"$there","system":"ps2","title":"${ps2.title}"}],"includesStates":false,"version":1}"""
        card.delete()
        val phone = withContext(Dispatchers.IO) { SaveBackup.restore(file("phone-ps2.zip", zip("manifest.json" to manifest.toByteArray(),
            "files/GameSystems/$there/pcsx2/memcards/Mcd001.ps2" to ours, "files/System/pcsx2/memcards/Mcd001.ps2" to shared))) }
        check("an iPhone backup's PS2 card becomes the game's own card here", card.isFile && card.readBytes().contentEquals(ours) && phone.files == 1, "${phone.files} files, ${card.length()}")
        card.delete()
        val older = withContext(Dispatchers.IO) { SaveBackup.restore(file("phone-ps2-shared.zip", zip("manifest.json" to manifest.toByteArray(),
            "files/System/pcsx2/memcards/Mcd001.ps2" to shared))) }
        check("one from before the iPhone gave each game its own card becomes the card of a game that has none", card.isFile && card.readBytes().contentEquals(shared) &&
            older.files == 1, "${older.files} files")
        val again = withContext(Dispatchers.IO) { SaveBackup.restore(file("phone-ps2-shared.zip", zip("manifest.json" to manifest.toByteArray(),
            "files/System/pcsx2/memcards/Mcd001.ps2" to ours))) }
        check("but never over a card the game has", card.readBytes().contentEquals(shared) && again.files == 0, "${again.files} files")
        val backup = withContext(Dispatchers.IO) { SaveBackup.create(false) }
        val names = java.util.zip.ZipFile(backup).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        check("a backup made here has the card where the iPhone keeps it", names.any { Regex("files/GameSystems/[0-9A-F-]{36}/pcsx2/memcards/Mcd001.ps2").matches(it) },
            names.filter { "pcsx2" in it })
        backup.delete()
        card.delete()

        // Kestrel Labs, and rewind on the Jaguar, whose states are large for rewind: off, then on through Labs.
        val labs = com.samgoldsteinm.kestrellab.ui.Labs
        labs.heavyRewind = false
        App.open(Page.Labs); delay(1500)
        check("Kestrel Labs offers rewind on the consoles with large states", shown("Rewind on N64, PSP, Dreamcast, Saturn, Jaguar and GameCube"), seen("Rewind"))
        shot("98-labs")
        App.back(); delay(700)
        val jaguar = Library.games.firstOrNull { it.fileName == "selftest.j64" } ?: return check("the Jaguar test program is there", false)
        Session.play(jaguar, fresh = true)
        if (!wait(30) { Session.stage == Session.Stage.Playing }) return check("the Jaguar starts", false, Session.problem)
        delay(4000)
        check("a Jaguar game doesn't rewind while Labs' switch is off", !Session.canRewind)
        labs.heavyRewind = true
        delay(15_000)
        check("with it on, it does", Session.canRewind)
        // Translated, keeping a moment may take longer than half a frame here: then moments come less often, and at last stop.
        val moments = Session.moments()
        say("Jaguar rewind at Labs' pace: ${moments.back.size} moments, the oldest ${moments.back.firstOrNull()} s ago; ${moments.none}")
        check("and keeps moments at Labs' pace, or stops when keeping them slows the game", moments.back.size > 1 || moments.none.contains("slowed the game down"), moments.none)
        if (moments.back.size <= 1) {
            say("so going back is tried with all the time it needs")
            Native.rewindPace(30, 30, 1000f, 96); Native.remember(0, 1); Native.remember(120, 1)
            delay(10_000)
        }
        Session.openRewind()
        check("rewind shows a Jaguar game's moments", wait(15) { RewindPlace.count > 1 }, "${RewindPlace.count}, ${Session.moments().none}")
        shot("99-heavy-rewind")
        val back = Session.moments().back
        val index = back.indices.filter { back[it] >= 2f }.minByOrNull { back[it] }
        check("they go back a few seconds", index != null, "${back.size}, the oldest ${back.firstOrNull()} s ago")
        if (index != null) {
            Session.goBack(index)
            check("the Jaguar plays on from a moment", wait(10) { !Session.paused && !Session.rewinding }, App.notice)
            val from = Native.frames()
            check("and runs", wait(5) { Native.frames() > from + 10 })
        }
        leave()
        labs.heavyRewind = false
    }

    /**
     * The experimental consoles' emulators themselves ("experimental"): both are in the app, and the first is opened as a game
     * opens it (the host's dlopen; System.loadLibrary would run a JNI_OnLoad meant for another app) with our own test file. This device has no Vulkan and little memory, so it must refuse it in words,
     * leave the app running, and refuse again the same way. Nothing is played. The keys and firmware are made up here.
     */
    private suspend fun experimentalCores() {
        library()
        val experimental = com.samgoldsteinm.kestrellab.emulation.Experimental
        val files = com.samgoldsteinm.kestrellab.library.SwitchFiles
        experimental.translated = true
        for (system in listOf(GameSystem.Switch, GameSystem.Switch2)) {
            check("${system.label}: its emulator is in this build", withContext(Dispatchers.IO) { experimental.coreHere(system.core) })
            val game = Library.games.firstOrNull { it.fileName == "selftest.nro" && it.system == system }
            check("${system.label}: our test file is there", game != null)
            if (game == null) continue
            val keys = File(SystemFiles.folder, files.keys(system)).apply { parentFile?.mkdirs(); writeText("made_up_key = 00112233445566778899aabbccddeeff\n") }
            val firmware = File(SystemFiles.folder, files.firmware(system)).apply { mkdirs() }
            val piece = File(firmware, "made-up.nca").apply { writeBytes(ByteArray(64)) }
            check("${system.label}: nothing more is asked for once both are added", SystemFiles.missing(system) == null, SystemFiles.missing(system))
            // This device's ARM translation stops the app at an instruction Eglantine reads the clock with as it opens
            // (CNTFRQ_EL0, which every real ARM processor has), so only a real device can show that one opening.
            if (system == GameSystem.Switch) for (time in 1..2) {
                Session.play(game, fresh = true)
                wait(60) { Session.stage != Session.Stage.Loading }
                val said = Session.problem
                check("${system.label}: the emulator starts and says what this device lacks ($time)", Session.stage == Session.Stage.Failed &&
                    said != null && (said.contains("memory") || said.contains("Vulkan")), "${Session.stage}: $said")
                if (time == 1) shot("97-experimental-${system.id}")
                leave()
            }
            piece.delete(); firmware.delete(); keys.delete()
        }
        experimental.translated = false
        for (name in listOf("Eden", "Eglantine")) {
            val source = runCatching { KestrelApp.context.assets.open("licenses/${name}_source.txt").bufferedReader().use { it.readText() } }.getOrDefault("")
            check("$name's licence, patch and build script come with the app", "src/libretro/libretro.cpp" in source && "cores/build-more.sh" in source &&
                runCatching { KestrelApp.context.assets.open("licenses/$name.txt").close() }.isSuccess, source.length)
        }
        // The longest of the licence texts, opened as a player would: a whole patch, in pieces.
        App.open(Page.Licences); delay(2500)
        for (time in 1..120) { if (nodes().any { node -> wordsOf(node).any { it == "Eglantine source" } && node.boundsInWindow.let { it.height > 20f && it.center.y < 1400f } }) break; swipe(0.6f) }
        check("the source's row opens", press("Eglantine source"))
        delay(3000); swipe(0.4f)
        check("and shows the patch", shown("is built from its published source") || shown("======== cores/patches") || shown("diff --git"))
        shot("98-experimental-source")
        App.back(); delay(700)
        val nes = Library.games.first { it.fileName == "selftest.nes" }
        Session.play(nes, fresh = true)
        wait(30) { Session.stage != Session.Stage.Loading }
        val from = Native.frames()
        check("another console's game plays after them", wait(10) { Native.frames() > from + 30 }, "${Session.stage}")
        leave()
    }

    /**
     * The two experimental consoles (Switch and Switch 2, on Eden and Eglantine): their games are found by the test file we
     * write (an NRO header, tools/make_test_roms.py), and one in a folder named for the Switch 2 is the Switch 2's; with no
     * core in this build (and none can run on this x86 emulator) a game says so plainly and stays in the library; System
     * files lists their keys and firmware; a game's settings offer docked or handheld and the resolution. Nothing is played.
     */
    private suspend fun experimental() {
        val switch = Library.games.firstOrNull { it.fileName == "selftest.nro" && it.system == GameSystem.Switch }
        val switch2 = Library.games.firstOrNull { it.fileName == "selftest.nro" && it.system == GameSystem.Switch2 }
        check("a Switch game of our own is found by its ending", switch != null, Library.games.filter { it.fileName == "selftest.nro" }.map { it.system })
        check("and one in a folder named Switch 2 is the Switch 2's", switch2 != null)
        if (switch == null || switch2 == null) return
        val experimental = com.samgoldsteinm.kestrellab.emulation.Experimental
        val why = withContext(Dispatchers.IO) { experimental.unavailable(GameSystem.Switch) }
        check("this build has no Switch emulator, or this device can't run it, and says which", why != null &&
            (why.contains("isn't included in this build") || why.contains("64-bit ARM")), why)

        App.open(Page.GameDetails(switch.id)); delay(2000)
        check("the game page marks the console experimental", shown("Experimental"), seen("Experimental"))
        check("and says before Play why it can't start", why != null && shown(why), seen("emulator"))
        shot("90-experimental-game-page")
        App.back(); delay(700)

        for (game in listOf(switch, switch2)) {
            Session.play(game, fresh = true)
            wait(30) { Session.stage != Session.Stage.Loading }
            val said = Session.problem
            check("${game.system.label}: Play says plainly why the game can't start", Session.stage == Session.Stage.Failed &&
                said == withContext(Dispatchers.IO) { experimental.unavailable(game.system) }, "${Session.stage}: $said")
            if (game === switch) shot("91-experimental-not-included")
            leave()
            check("${game.system.label}: the game stays in the library", Library.games.any { it.id == game.id })
        }

        com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = "switch"
        App.open(Page.SystemFiles); delay(2000)
        check("System files lists the Switch's keys and firmware, each with an Add", shown("prod.keys") && shown("title.keys") && shown("firmware") && shown("Add · needed"),
            seen("keys"))
        check("for the Switch 2 too", shown("from your own Switch 2"), seen("Switch 2"))
        check("nothing of them is there yet, so both say what they need", SystemFiles.missing(GameSystem.Switch)?.contains("prod.keys") == true &&
            SystemFiles.missing(GameSystem.Switch2)?.contains("prod.keys") == true, SystemFiles.missing(GameSystem.Switch))
        check("the firmware's row has a Folder button beside its Add", shown("Folder"), seen("Folder"))
        shot("92-experimental-system-files")
        // Made-up firmware: in a zip as a player would have it, then as a file by itself, and a file that is something else.
        val files = com.samgoldsteinm.kestrellab.library.SwitchFiles
        for (system in listOf(GameSystem.Switch, GameSystem.Switch2)) {
            val row = files.files().first { it.system == system && files.isFirmware(it) }
            val kept = File(SystemFiles.folder, row.name)
            val zipped = withContext(Dispatchers.IO) { files.addFirmware(row, listOf(file("made-up-firmware.zip",
                zip("Firmware/aa.nca" to ByteArray(64) { 1 }, "Firmware/bb.nca/00" to ByteArray(64) { 2 }, "Firmware/readme.txt" to ByteArray(8))))) }
            check("${system.label}: firmware is added from a zip", kept.list().orEmpty().sorted() == listOf("aa.nca", "bb.nca") && SystemFiles.has(row.name), "$zipped ${kept.list()?.toList()}")
            val loose = withContext(Dispatchers.IO) { files.addFirmware(row, listOf(file("cc.nca", ByteArray(64) { 3 }))) }
            check("${system.label}: and from a file picked by itself", File(kept, "cc.nca").length() == 64L, loose)
            val other = withContext(Dispatchers.IO) { files.addFirmware(row, listOf(file("notes.txt", "notes".toByteArray()))) }
            check("${system.label}: anything else is refused in words", kept.list().orEmpty().size == 3 && "isn't firmware" in other, other)
            SystemFiles.remove(row)
            check("${system.label}: and Remove takes it away", !SystemFiles.has(row.name))
        }
        App.back(); delay(700)
        com.samgoldsteinm.kestrellab.ui.SystemFilesSearch.query = ""

        App.open(Page.GameSettings(switch2.id)); delay(2000)
        check("a game's settings offer docked or handheld", shown("Console mode"), seen("mode"))
        check("and the resolution, docked and handheld", shown("Resolution") && shown("1080p docked"), seen("docked"))
        check("and no online rooms", GameSystem.Switch !in com.samgoldsteinm.kestrellab.emulation.OnlinePlay.systems && GameSystem.Switch2 !in com.samgoldsteinm.kestrellab.emulation.OnlinePlay.systems)
        shot("93-experimental-game-settings")
        swipe(0.5f); shot("93-experimental-game-settings-lower")
        App.back(); delay(700)
        GameSettings.change(switch2) { copy(switchMode = com.samgoldsteinm.kestrellab.emulation.SwitchMode.Handheld, resolution = "0.75x") }
        val chosen = GameSettings[switch2].view(GameSystem.Switch2) + com.samgoldsteinm.kestrellab.emulation.Resolution.options(GameSystem.Switch2, GameSettings[switch2].resolution)
        check("what is chosen becomes the emulator's options", chosen == mapOf("eglantine_mode" to "Handheld", "eglantine_resolution" to "0.75x"), chosen)
        GameSettings.change(switch2) { copy(switchMode = com.samgoldsteinm.kestrellab.emulation.SwitchMode.Docked, resolution = null) }
    }

    /**
     * Online through community servers (emulation/CommunityOnline.kt): Settings › Online, its first-time note, the guide,
     * a game's own switch and the pause menu's online entries; then what a game starts with when it is on: the options the
     * emulator runs with and the variables the patched cores read. No server is reached: the CI's emulator has no players.
     */
    private suspend fun communityOnline() {
        val online = com.samgoldsteinm.kestrellab.emulation.CommunityOnline
        val rules = com.samgoldsteinm.kestrellab.emulation.CommunityRules
        val store = online.store
        // As the cores read them: the host's environment, which Os.getenv doesn't reach on this emulator (Native.env).
        fun env(name: String): String? = Native.envValue(name)
        fun options() = Native.options().toList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
        store.set(rules.NOTICE_KEY, null)
        com.samgoldsteinm.kestrellab.emulation.OnlineConsole.entries.forEach { store.set(rules.key(it, "all"), null) }

        // The note is a dialog, a window of its own that nodes() doesn't walk: Compose names every root it makes, the dialog's too.
        val roots = mutableListOf<androidx.compose.ui.platform.ViewRootForTest>()
        val before = androidx.compose.ui.platform.ViewRootForTest.onViewCreatedCallback
        androidx.compose.ui.platform.ViewRootForTest.onViewCreatedCallback = { before?.invoke(it); roots += it }
        fun inDialog(): List<Pair<androidx.compose.ui.platform.ViewRootForTest, androidx.compose.ui.semantics.SemanticsNode>> = roots.filter { it.view.isAttachedToWindow }
            .flatMap { root -> mutableListOf<androidx.compose.ui.semantics.SemanticsNode>().also { all ->
                fun add(node: androidx.compose.ui.semantics.SemanticsNode) { all += node; node.children.forEach(::add) }
                add(root.semanticsOwner.unmergedRootSemanticsNode) }.map { root to it } }
        fun dialogShows(text: String) = inDialog().any { (_, node) -> wordsOf(node).any { text in it } }
        suspend fun dialogPress(label: String): Boolean {
            val (root, node) = inDialog().lastOrNull { (_, node) -> wordsOf(node).any { it == label } } ?: return false
            val box = node.boundsInWindow
            val began = android.os.SystemClock.uptimeMillis()
            for (action in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) {
                val event = android.view.MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, box.center.x, box.center.y, 0)
                event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                root.view.rootView.dispatchTouchEvent(event)
                event.recycle()
                delay(60)
            }
            delay(700)
            return true
        }

        App.open(Page.OnlineSettings); delay(1500)
        check("Settings › Online lists the community servers", shown("Nintendo Wi-Fi") && shown("Wiimmfi") && shown("WiiLink WFC"), seen("Wi-Fi"))
        shot("70-online-settings")
        check("turning a console on first shows the note about community servers", press(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Dreamcast.featureName) && wait(5) { dialogShows(rules.NOTICE_TITLE) }, roots.size)
        shot("71-online-notice")
        check("and Turn on turns it on", dialogPress("Turn on") && wait(5) { rules.noticeAccepted(store) && rules.enabledForAll(store, com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Dreamcast) })
        androidx.compose.ui.platform.ViewRootForTest.onViewCreatedCallback = before
        App.back(); delay(700)

        App.open(Page.OnlineGuide("friend")); delay(2500)
        check("How to play online starts with playing with a friend", shown("Play online") && shown("Step 1 of"), seen("Step"))
        shot("72-online-guide")
        check("its other guides are a tap away", press("Wii") && wait(5) { shown("Nintendo Wi-Fi") }, seen("Step"))
        shot("73-online-guide-wii")
        App.back(); delay(700)

        val gamecube = Library.games.firstOrNull { it.system == GameSystem.GameCube && it.fileName == "selftest.dol" }
        val psp = Library.games.firstOrNull { it.system == GameSystem.Psp && it.fileName.startsWith("selftest") }
        val ds = Library.games.firstOrNull { it.system == GameSystem.Ds && it.fileName.startsWith("selftest") }
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" }
        psp?.let {
            App.open(Page.GameSettings(it.id)); delay(1500)
            check("a PSP game's settings have its own online switch", shown(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Psp.featureName), seen("Online"))
            shot("74-online-game-switch")
            App.back(); delay(700)
        }

        // What a game starts with, on: the PSP's WLAN, server and nickname, the GameCube's adapter and DNS server.
        // Whatever the page did above: these check what a game starts with once online is on.
        store.set(rules.NOTICE_KEY, "true")
        store.set(rules.key(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Psp, "nickname"), "Kestrel")
        store.set(rules.key(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.GameCube, "all"), "true")
        store.set(rules.key(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Psp, "all"), "true")
        suspend fun started(game: Game?, what: String, test: suspend () -> Unit) {
            if (game == null) { say("no test game for $what"); return }
            Session.play(game, fresh = true)
            if (!wait(60) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) { check("$what starts", false, Session.problem); return leave() }
            delay(1500)
            test()
            leave()
        }
        started(psp, "the PSP online") {
            check("online, the PSP's WLAN is on with its server and nickname", options()["ppsspp_enable_wlan"] == "enabled" &&
                env("KESTREL_PPSSPP_ADHOC_SERVER") == rules.pspServers[0].host && env("KESTREL_USERNAME") == "Kestrel",
                "${options()["ppsspp_enable_wlan"]} ${env("KESTREL_PPSSPP_ADHOC_SERVER")} ${env("KESTREL_USERNAME")}")
            check("rewind and the timeline are off online", Session.community && !Session.canRewind && !Session.canOpenTimeline)
        }
        started(gamecube, "the GameCube online") {
            check("online, the GameCube's built-in adapter is plugged in, with Schtserv's DNS server", options()["dolphin_gc_sp1"] == "12" &&
                env("KESTREL_BBA_DNS") == rules.DEFAULT_GAMECUBE_DNS, "${options()["dolphin_gc_sp1"]} ${env("KESTREL_BBA_DNS")}")
        }
        if (online.dsCoreHere) {
            store.set(rules.key(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Ds, "all"), "true")
            started(ds, "the DS online") {
                val server = online.chosen()
                check("online, a DS game runs on melonDS DS", Native.coreName().contains("melonDS DS"), Native.coreName())
                check("with its Wi-Fi through the chosen community server", options()["melonds_network_mode"] == "indirect" &&
                    options()["melonds_firmware_wfc_dns"] == server?.dns && rules.isPublicIPv4(server?.dns.orEmpty()), "${options()["melonds_firmware_wfc_dns"]} ${server?.id}")
            }
        } else say("this build has no melonDS DS: the DS's online start isn't tried")

        // Off again: every variable cleared for a game that isn't online.
        com.samgoldsteinm.kestrellab.emulation.OnlineConsole.entries.forEach { store.set(rules.key(it, "all"), null) }
        started(nes, "the NES test program") {
            check("a game not online leaves every online variable cleared", rules.ENVIRONMENT.all { env(it) == null } && !Session.community,
                rules.ENVIRONMENT.filter { env(it) != null })
            Session.pause(); delay(1500)
            check("the pause menu offers to play online with a friend", shown("Play online with a friend"), seen("online"))
            shot("75-pause-play-online")
            Session.resume()
        }
        store.set(rules.key(com.samgoldsteinm.kestrellab.emulation.OnlineConsole.Psp, "nickname"), null)
        store.set(rules.NOTICE_KEY, null)
    }

    private suspend fun nesFeatures(game: Game) {
        withContext(Dispatchers.IO) { SaveStates.folder(game.id).deleteRecursively() }
        Prefs.autoSave = 2
        Prefs.shortcutsShown = true
        Prefs.shortcutSlots = ""
        Session.play(game, fresh = true)
        if (!wait(30) { Session.stage == Session.Stage.Playing }) { Prefs.autoSave = 30; return check("the NES test program starts", false, Session.problem) }
        delay(2000)
        check("the NES test program counts its frames in memory", counter().let { it != null && it > 10 }, counter())

        // Cheats: a code that makes the program read $5A at $0300, which turns its screen green.
        val code = com.samgoldsteinm.kestrellab.emulation.CheatCodes.canonical(GameSystem.Nes, "0300:5A")
        check("a cheat code is accepted for the NES", code != null, code)
        com.samgoldsteinm.kestrellab.emulation.Cheats.save(game, listOf(com.samgoldsteinm.kestrellab.emulation.Cheat("Green", code ?: "0300:5A", enabled = true)))
        check("a cheat turned on changes what the game reads", wait(5) { ram(0x302) == 0x5A }, ram(0x302))
        check("and what it shows", wait(5) { green(middle()) }, "#%06X".format(middle()))
        shot("61-cheat-on")
        com.samgoldsteinm.kestrellab.emulation.Cheats.save(game, com.samgoldsteinm.kestrellab.emulation.Cheats.saved(game.id).map { it.copy(enabled = false) })
        check("turned off, the game reads its own value again", wait(5) { ram(0x302) == 0 && blue(middle()) }, "${ram(0x302)}, #%06X".format(middle()))
        com.samgoldsteinm.kestrellab.emulation.Cheats.save(game, emptyList())

        // Auto saves every 2 seconds for the timeline, then the timeline itself.
        check("auto saves are made while it plays", wait(20) { SaveStates.list(game.id).count { it.series } >= 3 }, SaveStates.list(game.id).map { it.file.name })
        Prefs.autoSave = 0
        delay(2500)
        val series = SaveStates.list(game.id).filter { it.series }.sortedBy { it.time }
        Session.openTimeline()
        check("the timeline opens", wait(5) { Session.timeline && Session.paused })
        delay(1500)
        val now = counter() ?: 0
        val oldest = series.first()
        val label = java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(oldest.time))
        shot("62-timeline")
        val picked = press(label) && press("Play from here")
        check("a save on the timeline is picked and played from by touch", picked, label)
        if (!picked) Session.playFrom(oldest, test = false)
        check("the game plays on from it", wait(10) { !Session.paused && !Session.timeline }, App.notice)
        val back = counter() ?: -1
        check("from an older place: the frame counter went back", back in 0 until now - 60, "$now to $back")
        delay(1500)
        // Test: where the game is now goes on the timeline first.
        val before = SaveStates.list(game.id).filter { it.series }.maxOf { it.number }
        Session.openTimeline()
        wait(5) { Session.timeline }
        delay(1500)
        val place = counter() ?: 0
        val tested = press(label) && press("Test")
        check("Test is pressed on a save", tested)
        if (!tested) Session.playFrom(oldest, test = true)
        check("the tested save plays", wait(10) { !Session.paused && !Session.timeline } && (counter() ?: Int.MAX_VALUE) < place, "${counter()} after $place, ${App.notice}")
        val kept = SaveStates.list(game.id).filter { it.series }.maxByOrNull { it.number }
        check("Test keeps the place the game was at on the timeline", kept != null && kept.number == before + 1, kept?.file?.name)
        if (kept != null) {
            Session.playFrom(kept, test = false)
            wait(10) { !Session.paused }
            delay(300)
            val again = counter() ?: -1
            check("and playing from it goes back there", again in place..place + 90, "$place, then $again")
        }

        // The shortcuts, each tapped where it shows. Sideways, the console's housing leaves them no room: Full view shows them.
        TouchControls.setFullView(game.system, true)
        delay(2500)
        shot("63-shortcuts")
        val manual = SaveStates.list(game.id).count { !it.automatic }
        // The state is taken somewhere between pressing and its file being there: on a busy CI emulator that can be a second.
        val pressedAt = counter() ?: 0
        check("Save state on the strip saves", press(Shortcut.Save.label) && wait(10) { SaveStates.list(game.id).count { !it.automatic } == manual + 1 }, SaveStates.list(game.id).map { it.file.name })
        val saved = SaveStates.list(game.id).firstOrNull { !it.automatic }
        check("the save state is written whole", saved != null && saved.file.length() > 1000 && saved.core == Native.coreName(), "${saved?.file?.length()} bytes, ${saved?.core}")
        val at = counter() ?: 0
        delay(1500)
        Pads.touch(Pad.A); delay(400); Pads.touch(0); delay(500)
        check("A turns the screen red", red(middle()) && ram(0x301) == 1, "#%06X".format(middle()))
        check("Load last save on the strip loads it", press(Shortcut.Load.label) && wait(5) { blue(middle()) && ram(0x301) == 0 }, "#%06X".format(middle()))
        check("the loaded state is the one saved", (counter() ?: -1) in pressedAt - 10..at + 60, "saved between $pressedAt and $at, now ${counter()}")
        suspend fun rate(): Double { val from = Native.frames(); val began = System.nanoTime(); delay(3000); return (Native.frames() - from) / ((System.nanoTime() - began) / 1e9) }
        val normal = rate()
        check("Fast forward on the strip doubles the speed", press(Shortcut.FastForward.label) && Session.speed == 2f, Session.speed)
        check("and the game loop runs two frames in the time of one", Native.pace() == 2f, Native.pace())
        val fast = rate()
        say("frames a second: %.1f, fast forward %.1f".format(normal, fast))
        // How much faster it really goes depends on the device's spare speed: the CI's emulator, translating ARM code, has
        // little. So that is only said, above; what the app sets is checked.
        check("tapped again, it is back to normal", press(Shortcut.FastForward.label) && Session.speed == 1f && Native.pace() == 1f, "${Session.speed}, ${Native.pace()}")
        Session.holdFast(true)
        check("a controller's fast-forward button: twice the speed while held", Session.speed == 2f && Native.pace() == 2f, "${Session.speed}, ${Native.pace()}")
        Session.holdFast(false)
        check("and as it was when let go", Session.speed == 1f && Native.pace() == 1f, "${Session.speed}, ${Native.pace()}")
        check("Quick rewind on the strip opens rewind", press(Shortcut.QuickRewind.label) && wait(5) { Session.rewinding }, Session.rewinding)
        check("with moments to go back to", wait(15) { RewindPlace.count > 0 }, RewindPlace.count)
        shot("64-quick-rewind")
        Session.closeRewind(); Session.resume(); delay(1000)
        Prefs.shortcutSlots = Shortcut.write(listOf(Shortcut.Screenshot, Shortcut.Timeline, Shortcut.Menu, Shortcut.None))
        delay(1500)
        fun pictures(): List<Pair<Uri, String>> = KestrelApp.context.contentResolver.query(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(android.provider.MediaStore.Images.Media._ID, android.provider.MediaStore.Images.Media.DISPLAY_NAME),
            "${android.provider.MediaStore.Images.Media.RELATIVE_PATH} LIKE ?", arrayOf("Pictures/${com.samgoldsteinm.kestrellab.emulation.Screenshots.FOLDER}%"), null)?.use { rows ->
            buildList { while (rows.moveToNext()) add(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, rows.getLong(0)) to rows.getString(1)) }
        }.orEmpty()
        val had = withContext(Dispatchers.IO) { pictures() }
        check("Screenshot on the strip saves a picture to Pictures, Kestrel Lab", press(Shortcut.Screenshot.label) && wait(10) { pictures().size == had.size + 1 }, App.notice)
        val taken = withContext(Dispatchers.IO) { pictures() }.filter { it !in had }
        taken.firstOrNull()?.let { (uri, name) ->
            val picture = withContext(Dispatchers.IO) { KestrelApp.context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } }
            val colour = picture?.let { colourAt(it, it.width / 2f, it.height / 2f) } ?: 0
            check("named for the game, with the game's picture in it", name.startsWith(game.title) && blue(colour), "$name, #%06X".format(colour))
            withContext(Dispatchers.IO) { KestrelApp.context.contentResolver.delete(uri, null, null) }
        }
        check("Rewind timeline on the strip opens the timeline", press(Shortcut.Timeline.label) && wait(5) { Session.timeline }, Session.timeline)
        Session.closeTimeline(); Session.resume(); delay(800)
        check("Game menu on the strip pauses", press(Shortcut.Menu.label) && wait(5) { Session.paused }, Session.paused)
        Session.resume(); delay(800)
        Prefs.shortcutSlots = ""
        Prefs.setConsoleChoice("display", game.system, null)
        delay(1500)

        pictureAndGlow(game)
        passPlayerOne()
        leave()
        Prefs.autoSave = 30
        // How it runs here: the session was long enough to measure.
        val record = com.samgoldsteinm.kestrellab.emulation.FrameRates.get(game.id)
        check("the session's speed was measured", record != null && record.typical > 0f, record)
        App.open(Page.GameDetails(game.id)); delay(2500)
        check("the game's page says how it ran here", wait(10) { shown("Usually ") && shown("fps") }, seen("Usually") ?: seen("Play it for"))
        check("with a verdict", shown(com.samgoldsteinm.kestrellab.emulation.HowItRuns.Verdict.Well.words) || shown(com.samgoldsteinm.kestrellab.emulation.HowItRuns.Verdict.Slow.words), seen(" here"))
        shot("68-how-it-runs"); App.back(); delay(700)
    }

    /**
     * The power part ("power"): battery saver and the 30-second replay. Battery saver on the PSP test program, Off, On and
     * Automatic with a warm device made up by its test hook: the resolution it starts with, the notice, about half the
     * pictures shown, and the game's own pace and frame rate unchanged. The replay on the NES test program: saved from the
     * pause menu and a shortcut into Movies/Kestrel Lab, its length, its picture and sound tracks, and a picture from it
     * in the program's blue. Then the new settings, upright and sideways.
     */
    private suspend fun power() {
        library()
        // The PSP last: on a freshly started emulator the system's own updates can starve it of time for minutes.
        replayTest()
        powerSettings()
        batterySaverTest()
    }

    private suspend fun batterySaverTest() {
        val saver = com.samgoldsteinm.kestrellab.emulation.BatterySaver
        val psp = Library.games.firstOrNull { it.system == GameSystem.Psp && it.fileName.startsWith("selftest") }
            ?: return check("the PSP test program is there", false)
        val key = "ppsspp_internal_resolution"
        val was = Prefs.batterySaver
        GameSettings.change(psp) { copy(performance = null, resolution = null, batterySaver = null) }
        /** Frames made and pictures shown a second, over four seconds. */
        suspend fun rates(): Pair<Double, Double> {
            val frames = Native.frames(); val shown = Native.shown(); val began = System.nanoTime()
            delay(4000)
            val seconds = (System.nanoTime() - began) / 1e9
            return (Native.frames() - frames) / seconds to (Native.shown() - shown) / seconds
        }
        suspend fun start(): Map<String, String>? {
            App.notice = null
            Session.play(psp, fresh = true)
            if (!wait(90) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) { leave(); return null }
            // Translated and without a graphics chip, its first frames take a while here; it is measured once it runs.
            if (!wait(120) { Native.frames() > 60 }) say("the PSP made only ${Native.frames()} frames in two minutes")
            delay(1500)
            return Native.options().toList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
        }
        try {
            saver.testThermal = android.os.PowerManager.THERMAL_STATUS_NONE
            saver.testLowBattery = false
            Prefs.batterySaver = com.samgoldsteinm.kestrellab.emulation.BatterySaving.Off
            val off = start() ?: return check("the PSP test program starts", false, Session.problem)
            check("battery saver off: the PSP starts at its usual resolution", off[key] == "960x544", off[key])
            delay(3000)
            val (madeOff, shownOff) = rates()
            check("and it is not on", !saver.active)
            say("battery saver off: %.1f frames a second made, %.1f shown".format(madeOff, shownOff))
            leave()

            Prefs.batterySaver = com.samgoldsteinm.kestrellab.emulation.BatterySaving.On
            val on = start() ?: return check("the PSP test program starts with battery saver on", false, Session.problem)
            check("battery saver on: the PSP starts at the console's own resolution", on[key] == "480x272", on[key])
            check("it says so", wait(5) { App.notice?.startsWith("Battery saver is on") == true }, App.notice)
            shot("80-battery-saver-on")
            delay(1000)
            val (madeOn, shownOn) = rates()
            say("battery saver on: %.1f frames a second made, %.1f shown".format(madeOn, shownOn))
            check("the game keeps its pace and speed", Native.pace() == 1f && Session.speed == 1f && Native.rate() > 59f, "${Native.pace()}, ${Native.rate()}")
            check("it makes as many frames as with battery saver off", madeOn >= madeOff * 0.8, "%.1f against %.1f".format(madeOn, madeOff))
            // Only where it makes more than 40 a second does leaving pictures out apply.
            check("about 30 pictures a second are shown", shownOn <= 34.0 && (madeOn < 42 || shownOn < madeOn * 0.7), "%.1f of %.1f".format(shownOn, madeOn))
            leave()

            Prefs.batterySaver = com.samgoldsteinm.kestrellab.emulation.BatterySaving.Auto
            val cool = start() ?: return check("the PSP test program starts with battery saver automatic", false, Session.problem)
            check("automatic, the device cool and the battery fine: the usual resolution", cool[key] == "960x544" && !saver.active, cool[key])
            delay(2000)
            saver.testThermal = android.os.PowerManager.THERMAL_STATUS_MODERATE
            check("the device warm: it comes on by itself while the game plays", wait(12) { saver.active }, saver.active)
            check("with a notice that says why", wait(3) { App.notice?.contains("the device is warm") == true }, App.notice)
            shot("81-battery-saver-warm")
            delay(1000)
            val (madeWarm, shownWarm) = rates()
            say("battery saver warm: %.1f frames a second made, %.1f shown".format(madeWarm, shownWarm))
            check("and the game keeps its pace", Native.pace() == 1f && madeWarm >= madeOff * 0.8, "%.1f, pace ${Native.pace()}".format(madeWarm))
            leave()
            check("it is off once the game ends", !saver.active)
            val warmStart = start()
            check("started warm, the PSP is at its own resolution", warmStart?.get(key) == "480x272", warmStart?.get(key))
            leave()

            saver.testThermal = android.os.PowerManager.THERMAL_STATUS_NONE
            saver.testLowBattery = true
            check("a low battery not charging turns it on too", saver.reason(psp) == "the battery is low", saver.reason(psp))
            check("never in an online room", saver.resolution(psp, room = true, chosen = mapOf(key to "960x544")) == null)
            val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" }
            check("and not for a light console", nes != null && saver.reason(nes) == null)
            GameSettings.change(psp) { copy(batterySaver = com.samgoldsteinm.kestrellab.emulation.BatterySaving.Off) }
            check("a game's own Off wins", saver.reason(psp) == null)
        } finally {
            saver.testThermal = null
            saver.testLowBattery = null
            Prefs.batterySaver = was
            GameSettings.change(psp) { copy(batterySaver = null) }
        }
    }

    private suspend fun replayTest() {
        val replay = com.samgoldsteinm.kestrellab.emulation.Replay
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there", false)
        val resolver = KestrelApp.context.contentResolver
        val videos = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        fun clips(): List<Uri> = resolver.query(videos, arrayOf(android.provider.MediaStore.Video.Media._ID),
            "${android.provider.MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("Movies/${replay.FOLDER}%"), null)?.use { rows ->
            buildList { while (rows.moveToNext()) add(android.content.ContentUris.withAppendedId(videos, rows.getLong(0))) }
        }.orEmpty()
        val made = mutableListOf<Uri>()
        /** A saved clip: its length in seconds, its tracks' kinds and the colour in the middle of a picture from its middle. */
        fun look(uri: Uri): Triple<Double, List<String>, Int> {
            val colours = mutableListOf<String>()
            // A copy for the CI's artifacts (tools/selftest.sh takes the netdump folder).
            KestrelApp.context.getExternalFilesDir("netdump")?.let { dump ->
                runCatching { resolver.openInputStream(uri)?.use { input -> File(dump, "replay-${made.size}.mp4").outputStream().use { input.copyTo(it) } } }
            }
            val tracks = android.media.MediaExtractor().run {
                try { setDataSource(KestrelApp.context, uri, null); (0 until trackCount).map { getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME).orEmpty() } }
                finally { release() }
            }
            val reader = android.media.MediaMetadataRetriever()
            return try {
                reader.setDataSource(KestrelApp.context, uri)
                val length = (reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000.0
                // Pictures through the clip, said; the one from its middle is checked.
                for (share in listOf(0.1, 0.3, 0.7, 0.95)) reader.getFrameAtTime((length * share * 1e6).toLong(), android.media.MediaMetadataRetriever.OPTION_CLOSEST)
                    ?.let { colours += "%.0f%%: #%06X".format(share * 100, colourAt(it, it.width / 2f, it.height / 2f)) }
                val picture = reader.getFrameAtTime((length * 500_000).toLong(), android.media.MediaMetadataRetriever.OPTION_CLOSEST)
                say("the clip's pictures: ${colours.joinToString()}, ${picture?.width}x${picture?.height}")
                Triple(length, tracks, picture?.let { colourAt(it, it.width / 2f, it.height / 2f) } ?: 0)
            } finally { reader.release() }
        }
        val before = withContext(Dispatchers.IO) { clips() }
        try {
            Prefs.keepReplay = false
            Session.play(nes, fresh = true)
            if (!wait(30) { Session.stage == Session.Stage.Playing }) return check("the NES test program starts", false, Session.problem)
            delay(2000)
            check("with Keep a 30-second replay off, nothing is recorded", !replay.running)
            suspend fun rate(): Double { val from = Native.frames(); val began = System.nanoTime(); delay(4000); return (Native.frames() - from) / ((System.nanoTime() - began) / 1e9) }
            val without = rate()
            Session.replaySetting(true)
            check("turned on, the replay starts", wait(10) { replay.running }, replay.running)
            delay(4000)
            val with = rate()
            Native.recordProbe(); delay(1500)
            val drawn = Native.recordProbe()
            check("what is drawn for the encoder is the game's picture", drawn >= 0 && blue(drawn), "#%06X".format(drawn))
            delay(2500)
            check("about 12 seconds are kept", replay.keptSeconds() in 9.0..14.0, replay.keptSeconds())
            say("frames a second without the replay %.1f, with it %.1f; kept: %s".format(without, with, replay.describe()))
            // The CI's emulator draws in software and reads each picture back for the encoder: on it the replay costs
            // much more than on a device's graphics chip. The game's pace is what the app sets.
            check("the game keeps its pace", Native.pace() == 1f && Session.speed == 1f, Native.pace())
            Session.pause(); delay(1500)
            check("the pause menu offers Save last 30 seconds", shown("Save last 30 seconds"), seen("Save last"))
            shot("82-replay-pause-menu")
            check("Save last 30 seconds is pressed", press("Save last 30 seconds"))
            check("it is saved", wait(20) { App.notice?.startsWith("Saved the last") == true }, App.notice)
            val first = withContext(Dispatchers.IO) { clips() }.filter { it !in before }
            made += first
            check("one video is in Movies, Kestrel Lab", first.size == 1, first.size)
            first.firstOrNull()?.let { uri ->
                val (length, tracks, colour) = withContext(Dispatchers.IO) { look(uri) }
                check("as long as the time played (12 s)", length in 9.0..14.5, length)
                check("with a picture track and a sound track", "video/avc" in tracks && "audio/mp4a-latm" in tracks, tracks)
                check("and the test program's blue in its picture", blue(colour), "#%06X".format(colour))
            }
            Session.resume(); delay(1500)
            // The shortcut, with a clip made shorter than what is kept, so the oldest is left out as after 30 seconds.
            replay.seconds = 5.0
            Prefs.shortcutsShown = true
            Prefs.shortcutSlots = Shortcut.write(listOf(Shortcut.Replay, Shortcut.Save, Shortcut.Load, Shortcut.FastForward))
            TouchControls.setFullView(nes.system, true)
            delay(2500)
            shot("83-replay-shortcut")
            App.notice = null
            check("Save last 30 seconds on the strip saves", press(Shortcut.Replay.label) && wait(20) { App.notice?.startsWith("Saved the last") == true }, App.notice)
            val second = withContext(Dispatchers.IO) { clips() }.filter { it !in before && it !in made }
            made += second
            second.firstOrNull()?.let { uri ->
                val (length, tracks, colour) = withContext(Dispatchers.IO) { look(uri) }
                check("only the last of it: the oldest is left out", length in 3.5..5.5, length)
                check("again with both tracks and the blue", tracks.size == 2 && blue(colour), "$tracks, #%06X".format(colour))
            } ?: check("a second video is there", false)
            replay.seconds = 30.0
            Prefs.shortcutSlots = ""
            Prefs.setConsoleChoice("display", nes.system, null)
            leave()
            check("after the game, what was kept can still be saved", replay.held && !replay.running, "${replay.held}, ${replay.running}")
            App.quickMenu = true; delay(1500)
            check("from the quick menu", shown("Save the last 30 seconds"), seen("Save the last"))
            shot("84-replay-quick-menu")
            App.quickMenu = false; delay(700)
            Session.replaySetting(false)
            check("turned off, nothing is kept", wait(5) { !replay.held && !replay.running })
        } finally {
            replay.seconds = 30.0
            Prefs.keepReplay = false
            if (App.playing != null) leave()
            // Only the videos this test made.
            withContext(Dispatchers.IO) { made.forEach { runCatching { resolver.delete(it, null, null) } } }
        }
    }

    /** The new rows, upright and sideways: Settings › Display (battery saver), Settings › Playing (replay), a PSP game's own. */
    private suspend fun powerSettings() {
        val activity = screen ?: return
        val psp = Library.games.firstOrNull { it.system == GameSystem.Psp && it.fileName.startsWith("selftest") }
        try {
            for ((side, turn) in listOf("upright" to android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                    "sideways" to android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)) {
                activity.requestedOrientation = turn
                delay(3000)
                Prefs.settingsPart = SettingsPart.Display
                App.open(Page.Settings); delay(1500)
                check("Settings › Display has Battery saver ($side)", shown("Battery saver"))
                swipe(0.45f)
                shot("85-battery-saver-setting-$side")
                App.back(); delay(700)
                Prefs.settingsPart = SettingsPart.Playing
                App.open(Page.Settings); delay(1500)
                check("Settings › Playing has Keep a 30-second replay ($side)", shown("Keep a 30-second replay"))
                shot("87-replay-setting-$side")
                App.back(); delay(700)
                if (psp != null) {
                    App.open(Page.GameSettings(psp.id)); delay(1500)
                    check("a PSP game's own settings have Battery saver ($side)", shown("Battery saver"))
                    shot("88-battery-saver-game-$side")
                    App.back(); delay(700)
                }
            }
        } finally {
            activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            Prefs.settingsPart = SettingsPart.Display
            delay(2000)
        }
    }

    /** Adjust picture (smaller and moved) and ambient glow, seen in the pixels of the screen. */
    private suspend fun pictureAndGlow(game: Game) {
        val sideways = KestrelApp.context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        Prefs.ambientGlow = false; Session.applyArea(); delay(1200)
        val usual = placed() ?: return check("the picture's place is known", false)
        val first = onScreen() ?: return check("the screen's picture can be read", false)
        check("the picture is where the host put it", blue(colourAt(first, usual[0] + usual[2] / 2, usual[1] + usual[3] / 2)), "#%06X at %s".format(colourAt(first, usual[0] + usual[2] / 2, usual[1] + usual[3] / 2), usual.toList()))
        // As the player does: the pause menu's Adjust picture, over the paused game.
        Session.pause(); delay(1500)
        val opened = press("Adjust picture") && PictureAdjust.editing != null
        check("Adjust picture opens from the pause menu", opened)
        if (!opened) PictureAdjust.begin(game, sideways)
        PictureAdjust.nudge(zoomBy = 0.6f)
        delay(800)
        val small = placed() ?: usual
        check("Adjust picture makes it smaller", kotlin.math.abs(small[2] - usual[2] * 0.6f) < usual[2] * 0.05f, "${usual.toList()} to ${small.toList()}")
        // Where the picture was and is no more: the bars around it, black without the glow.
        val barX = usual[0] + usual[2] * 0.08f
        val barY = usual[1] + usual[3] / 2
        var now = onScreen()
        val dark = now?.let { colourAt(it, barX, barY) } ?: -1
        check("the space it left is black without ambient glow", dark in 0..0x101010 || (dark shr 16 and 255) + (dark shr 8 and 255) + (dark and 255) < 40, "#%06X".format(dark))
        check("and the smaller picture is drawn there", now?.let { blue(colourAt(it, small[0] + small[2] / 2, small[1] + small[3] / 2)) } == true)
        shot("65-adjust-smaller")
        Prefs.ambientGlow = true; Session.applyArea(); delay(1500)
        now = onScreen()
        val glow = now?.let { colourAt(it, barX, barY) } ?: 0
        check("ambient glow fills it with the game's colours", (glow and 255) > 24 && (glow and 255) > (glow shr 16 and 255), "#%06X".format(glow))
        shot("66-ambient-glow")
        PictureAdjust.nudge(dx = 0.15f)
        delay(800)
        val moved = placed() ?: small
        check("Adjust picture moves it", kotlin.math.abs(moved[0] - small[0] - 0.15f * PictureAdjust.width) < 6f, "${small[0]} to ${moved[0]}, a space ${PictureAdjust.width} wide")
        now = onScreen()
        check("and it is drawn where it was moved", now?.let { blue(colourAt(it, moved[0] + moved[2] * 0.9f, moved[1] + moved[3] / 2)) } == true)
        val kept = press("Save") && PictureAdjust.editing == null
        check("Save keeps it", kept)
        if (!kept) PictureAdjust.finish(save = true)
        check("its place is kept for the game", (if (sideways) GameSettings[game].pictureSideways else GameSettings[game].pictureUpright)?.zoom?.let { kotlin.math.abs(it - 0.6f) < 0.01f } == true,
            GameSettings[game].let { if (sideways) it.pictureSideways else it.pictureUpright })
        delay(1200)
        check("the pause menu's Glow turns the glow off", press("Glow") && !Prefs.ambientGlow, Prefs.ambientGlow)
        check("and on", press("Glow") && Prefs.ambientGlow, Prefs.ambientGlow)
        check("the pause menu's Reset picture is pressed", press("Reset picture"))
        if (GameSettings[game].pictureSideways != null || GameSettings[game].pictureUpright != null) PictureAdjust.resetAll(game)
        delay(800)
        check("Reset picture puts it back", placed()?.let { kotlin.math.abs(it[2] - usual[2]) < 2f } == true, placed()?.toList())
        Session.resume(); delay(800)
    }

    /** Two phones as controllers: Pass Player 1 in the pause menu hands the first seat to the second. */
    private suspend fun passPlayerOne() {
        PhonePads.turn(true)
        if (!wait(10) { PhonePads.running }) return check("phones can join for Pass Player 1", false, PhonePads.problem)
        val one = TestPad(PhonePads.code)
        check("a first phone joins", wait(10) { PhonePads.names.size == 1 }, one.said.toList())
        val first = PhonePads.names.keys.single()
        val two = TestPad(PhonePads.code)
        check("a second phone joins", wait(10) { PhonePads.names.size == 2 }, two.said.toList())
        val second = PhonePads.names.keys.first { it != first }
        check("as player 2", Pads.player(first) == 1 && Pads.player(second) == 2, "${Pads.player(first)} ${Pads.player(second)}")
        Session.pause(); delay(1500)
        shot("67-pass-player-one")
        val tapped = press("Pass Player 1")
        check("Pass Player 1 shows in the pause menu with two controllers, and is pressed", tapped)
        if (!tapped) Pads.passPlayerOne()
        check("the second phone is player 1, and the first player 2", Pads.player(second) == 1 && Pads.player(first) == 2, "${Pads.player(first)} ${Pads.player(second)}")
        Session.resume(); delay(600)
        two.held = 1 shl 14
        check("the new player 1's buttons are player 1's", wait(5) { (Pads.first[0] and Pad.RIGHT) != 0 }, Pads.first.toList())
        two.held = 0
        one.held = 1 shl 14
        delay(800)
        check("and the old player 1's are not", (Pads.first[0] and Pad.RIGHT) == 0, Pads.first.toList())
        one.held = 0
        one.close(); two.close()
        wait(8) { PhonePads.names.isEmpty() }
        PhonePads.turn(false)
        wait(5) { !PhonePads.running }
        Session.resume(); delay(500)
    }

    /** Save export through its own code: a cartridge save, a PlayStation card and a GameCube card, byte for byte. */
    private suspend fun exports(nes: Game) {
        val context = KestrelApp.context
        val work = File(context.cacheDir, "selftest-export").apply { deleteRecursively(); mkdirs() }
        suspend fun take(game: Game, title: String): ByteArray? {
            val choice = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.library.SaveExport.groups(game) }.flatMap { it.choices }.firstOrNull { it.title == title }
                ?: return null
            val made = com.samgoldsteinm.kestrellab.library.SaveExport.make(game, choice) ?: return null
            // Where the player would pick: here a file of our own, through the same copy.
            val to = File(work, choice.name)
            withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.library.SaveExport.copy(made, Uri.fromFile(to)) }
            return to.readBytes()
        }
        // The NES program's own battery save ("KSTL" and a count of starts), written by the emulator when the game closed.
        val battery = File(context.filesDir, "Saves/${nes.id}.sav")
        check("the NES program's in-game save is kept", wait(10) { battery.isFile && String(battery.readBytes().copyOf(4)) == "KSTL" }, battery.length())
        val sav = take(nes, ".sav")
        check("a cartridge save is exported as .sav, byte for byte", sav != null && sav.contentEquals(battery.readBytes()), sav?.size)
        check("and as .srm", take(nes, ".srm")?.contentEquals(battery.readBytes()) == true)

        val ps1 = Library.games.firstOrNull { it.system == GameSystem.Ps1 && it.fileName == "selftest.cue" }
        if (ps1 == null) check("the PlayStation test disc is there", false) else {
            val file = File(context.filesDir, "Saves/${ps1.id}.sav")
            val kept = file.takeIf { it.isFile }?.readBytes()
            val blocks = ByteArray(0x2000) { (it * 7 + 3).toByte() }.also { it[0] = 'S'.code.toByte(); it[1] = 'C'.code.toByte() }
            val card = com.samgoldsteinm.kestrellab.library.SaveFormats.ps1Put(com.samgoldsteinm.kestrellab.library.SaveFormats.ps1Format(),
                com.samgoldsteinm.kestrellab.library.SaveFormats.Ps1Save("BASLUS-99999KESTREL", blocks))!!
            file.parentFile!!.mkdirs(); file.writeBytes(card)
            check("a PlayStation card is exported whole as .mcd", take(ps1, ".mcd")?.contentEquals(card) == true)
            val single = take(ps1, "BASLUS-99999KESTREL")
            check("and one save of it as .mcs", single != null && com.samgoldsteinm.kestrellab.library.SaveFormats.ps1Single("mcs", single)?.blocks?.contentEquals(blocks) == true, single?.size)
            if (kept != null) file.writeBytes(kept) else file.delete()
        }

        val gc = Library.games.firstOrNull { it.system == GameSystem.GameCube && it.fileName == "selftest.dol" }
        if (gc == null) check("the GameCube test program is there", false) else {
            val folder = File(context.filesDir, "Saves/${gc.id}/User/GC/USA/Card A")
            val made = !folder.exists()
            folder.mkdirs()
            val gci = ByteArray(0x40 + 0x2000) { if (it >= 0x40) (it * 13 + 1).toByte() else 0 }.also { data ->
                "KSTE01".toByteArray().copyInto(data, 0); data[6] = 0xFF.toByte(); "Kestrel test save".toByteArray().copyInto(data, 8); data[0x39] = 1
            }
            val file = File(folder, "01-KSTE-Kestrel test save.gci").apply { writeBytes(gci) }
            check("a GameCube save is exported as .gci", take(gc, "Kestrel test save")?.contentEquals(gci) == true)
            val raw = take(gc, ".raw")
            val back = raw?.let { com.samgoldsteinm.kestrellab.library.SaveFormats.cardSaves(it) }
            check("and on a whole card as .raw, which reads back the same save", back != null && back.size == 1 && back[0].bytes.copyOfRange(0x40, back[0].bytes.size).contentEquals(gci.copyOfRange(0x40, gci.size)) &&
                back[0].code == "KSTE" && back[0].name == "Kestrel test save", "${raw?.size} bytes, ${back?.map { it.name }}")
            file.delete()
            if (made) File(context.filesDir, "Saves/${gc.id}/User/GC/USA").deleteRecursively()
        }
        work.deleteRecursively()
    }

    /** Switch disc, with a set of two discs of our own in a .m3u. */
    private suspend fun discs() {
        val set = Library.games.firstOrNull { it.extension == "m3u" } ?: return check("a game of two discs (.m3u) is in the library", false, Library.games.filter { it.system == GameSystem.Ps1 }.map { it.fileName })
        check("the .m3u's discs are one game", Library.games.none { it.fileName.startsWith("Kestrel Two Discs (Disc") }, Library.games.filter { "Two Discs" in it.fileName }.map { it.fileName })
        Session.play(set, fresh = true)
        if (!wait(60) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) { check("the game of two discs starts", false, Session.problem); return leave() }
        check("it starts with both discs, the first in", wait(10) { com.samgoldsteinm.kestrellab.emulation.DiscSwitch.discs == (1 to 2) }, com.samgoldsteinm.kestrellab.emulation.DiscSwitch.discs)
        Session.pause(); delay(1200)
        shot("70-switch-disc")
        check("the pause menu shows which disc is in", shown("1 of 2"), seen(" of "))
        val switched = press("Disc 1 of 2")
        check("its Disc button is pressed", switched)
        if (!switched) com.samgoldsteinm.kestrellab.emulation.DiscSwitch.next()
        check("Switch disc puts the second in", wait(10) { com.samgoldsteinm.kestrellab.emulation.DiscSwitch.discs == (2 to 2) }, com.samgoldsteinm.kestrellab.emulation.DiscSwitch.discs)
        check("as the emulator says", Native.discs()?.getOrNull(1) == 1, Native.discs()?.toList())
        com.samgoldsteinm.kestrellab.emulation.DiscSwitch.next()
        check("and again goes round to the first", wait(10) { Native.discs()?.getOrNull(1) == 0 }, Native.discs()?.toList())
        Session.resume()
        leave()
    }

    /** The DS's two screens in each layout: the picture's shape, both screens drawn. */
    private suspend fun layouts() {
        val ds = Library.games.firstOrNull { it.system == GameSystem.Ds && it.fileName.startsWith("selftest") } ?: return check("the DS test program is there", false)
        Session.play(ds, fresh = true)
        if (!wait(60) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) { check("the DS starts for its layouts", false, Session.problem); return leave() }
        wait(20) { blue(middle()) }
        val expected = mapOf(com.samgoldsteinm.kestrellab.emulation.ScreenLayout.Stacked to 256f / 384, com.samgoldsteinm.kestrellab.emulation.ScreenLayout.SideBySide to 512f / 192,
            com.samgoldsteinm.kestrellab.emulation.ScreenLayout.OneScreen to 256f / 192)
        for (layout in com.samgoldsteinm.kestrellab.emulation.ScreenLayout.entries.drop(1)) {
            GameSettings.change(ds) { copy(screens = layout) }
            delay(2500)
            val data = Native.picture()
            val shape = if (data == null) 0f else data[0].toFloat() / data[1]
            fun at(x: Float, y: Float) = if (data == null) 0 else data[3 + data[0] * (data[1] * y).toInt() + (data[0] * x).toInt()] and 0xFFFFFF
            say("DS ${layout.name}: ${data?.get(0)}x${data?.get(1)}")
            expected[layout]?.let { check("DS ${layout.label}: the picture is the shape it should be", kotlin.math.abs(shape - it) < 0.05f, "${data?.get(0)}x${data?.get(1)}") }
            if (layout == com.samgoldsteinm.kestrellab.emulation.ScreenLayout.BigAndSmall) check("DS ${layout.label}: wider than it is tall", shape > 1.5f, "${data?.get(0)}x${data?.get(1)}")
            val points = when (layout) {
                com.samgoldsteinm.kestrellab.emulation.ScreenLayout.Stacked -> listOf(0.5f to 0.25f, 0.5f to 0.75f)
                com.samgoldsteinm.kestrellab.emulation.ScreenLayout.SideBySide -> listOf(0.25f to 0.5f, 0.75f to 0.5f)
                com.samgoldsteinm.kestrellab.emulation.ScreenLayout.BigAndSmall -> listOf(0.3f to 0.5f, 0.85f to 0.75f)
                else -> listOf(0.5f to 0.5f)
            }
            check("DS ${layout.label}: every screen shown is drawn", points.all { (x, y) -> blue(at(x, y)) }, points.map { (x, y) -> "#%06X".format(at(x, y)) })
            shot("71-ds-${layout.name}")
        }
        GameSettings.change(ds) { copy(screens = com.samgoldsteinm.kestrellab.emulation.ScreenLayout.Automatic, swapScreens = false) }
        leave()
    }

    /** The performance profile and widescreen, as the options the emulators are started with. */
    private suspend fun profiles() {
        suspend fun optionsOf(game: Game): Map<String, String>? {
            Session.play(game, fresh = true)
            if (!wait(90) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) { leave(); return null }
            val options = Native.options().toList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
            delay(1500)
            leave()
            return options
        }
        val psp = Library.games.firstOrNull { it.system == GameSystem.Psp && it.fileName.startsWith("selftest") }
        if (psp == null) check("the PSP test program is there", false) else {
            val key = "ppsspp_internal_resolution"
            for ((profile, value) in listOf(com.samgoldsteinm.kestrellab.emulation.PerformanceProfile.Performance to "480x272",
                    com.samgoldsteinm.kestrellab.emulation.PerformanceProfile.Quality to "1440x816", com.samgoldsteinm.kestrellab.emulation.PerformanceProfile.Balanced to "960x544")) {
                GameSettings.change(psp) { copy(performance = profile) }
                val options = optionsOf(psp)
                check("PSP with the ${profile.label} profile starts at $value", options?.get(key) == value, options?.get(key) ?: Session.problem)
            }
            GameSettings.change(psp) { copy(performance = null) }
        }
        val gc = Library.games.firstOrNull { it.system == GameSystem.GameCube && it.fileName == "selftest.dol" }
        if (gc == null) check("the GameCube test program is there", false) else {
            GameSettings.change(gc) { copy(widescreen = true) }
            val wide = optionsOf(gc)
            check("GameCube with widescreen on starts with Dolphin's widescreen hack", wide?.get("dolphin_widescreen_hack") == "enabled", wide?.get("dolphin_widescreen_hack") ?: Session.problem)
            GameSettings.change(gc) { copy(widescreen = false) }
            val plain = optionsOf(gc)
            check("and without it when it is off", plain != null && plain["dolphin_widescreen_hack"] != "enabled", plain?.get("dolphin_widescreen_hack"))
        }
    }

    /**
     * A game that stops making pictures (here its emulator is held still from outside, as a stuck one would be): the
     * not-responding card, Wait, then End game, which keeps a report and starts the app again; that start goes on in
     * [featuresAfter].
     */
    private suspend fun stall(game: Game) {
        Session.play(game, fresh = true)
        if (!wait(30) { Session.stage == Session.Stage.Playing }) return check("the NES test program starts again", false, Session.problem)
        delay(3000)
        Native.run(false)
        check("a game that stops making pictures is noticed", wait(25) { com.samgoldsteinm.kestrellab.emulation.Watchdog.stalled != null })
        delay(800)
        check("its not-responding card shows", shown("isn't responding") && shown("Wait") && shown("End game"), seen("responding"))
        shot("72-not-responding")
        check("Wait closes the card", press("Wait") && wait(3) { com.samgoldsteinm.kestrellab.emulation.Watchdog.stalled == null })
        Native.run(true)
        val frames = Native.frames()
        check("the game goes on", wait(5) { Native.frames() > frames + 10 })
        delay(4000)
        check("and the card stays away while it plays", com.samgoldsteinm.kestrellab.emulation.Watchdog.stalled == null)
        Native.run(false)
        check("stopped again, the card comes back", wait(25) { com.samgoldsteinm.kestrellab.emulation.Watchdog.stalled != null })
        delay(800)
        File(KestrelApp.context.filesDir, NEXT).writeText("features-after\n$failures\n${game.id}\n${System.currentTimeMillis()}")
        say("End game: the app ends the game and starts again by itself")
        if (!press("End game")) {
            check("End game is on the card", false)
            com.samgoldsteinm.kestrellab.emulation.Watchdog.endGame(game)
        }
        delay(15_000)
        File(KestrelApp.context.filesDir, NEXT).delete()
        check("End game starts the app again", false)
    }

    /** After End game: the report in the list, the save kept, the report opened and shared, the game's page. */
    private suspend fun featuresAfter() {
        wait(30) { Library.games.isNotEmpty() }
        delay(2000)
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there after the restart", false)
        check("the app started again after End game", true)
        val report = withContext(Dispatchers.IO) { com.samgoldsteinm.kestrellab.emulation.CrashReports.of(nes.id) }
            .firstOrNull { it.kind == com.samgoldsteinm.kestrellab.emulation.CrashReport.Kind.Frozen && System.currentTimeMillis() - it.time < 10 * 60_000 }
        check("a report of the game that stopped responding is kept", report != null && report.game == nes.title && "stopped responding" in report.message, report?.message)
        val save = File(KestrelApp.context.filesDir, "Saves/${nes.id}.sav")
        check("its in-game save was kept", save.isFile && String(save.readBytes().copyOf(4)) == "KSTL", save.length())
        App.open(Page.CrashReports); delay(2000)
        check("Crash reports lists it", shown(nes.title) && shown(com.samgoldsteinm.kestrellab.emulation.CrashReport.Kind.Frozen.words), seen(nes.title))
        shot("73-crash-reports")
        if (report != null) {
            App.open(Page.CrashReport(report.id)); delay(2000)
            check("the report opens, with its log", shown("Send report") && shown("Kestrel Lab crash report"), seen("crash report"))
            shot("74-crash-report")
            val sent = File(KestrelApp.context.filesDir, "logs/share/kestrel-lab-crash-report.txt").apply { delete() }
            check("Send report is pressed", press("Send report"))
            check("it is handed to the share sheet as a file, whole", wait(10) { sent.isFile && sent.readText() == report.text() }, sent.length())
            delay(2500)
            shot("75-crash-report-share")
            // Back from the share sheet.
            screen?.let { it.startActivity(android.content.Intent(it, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
            delay(2500)
            App.back(); delay(700)
        }
        App.back(); delay(700)
        App.open(Page.GameDetails(nes.id)); delay(2500)
        check("the game's page says it had problems here", shown(com.samgoldsteinm.kestrellab.emulation.HowItRuns.Verdict.Problems.words), seen(" here"))
        shot("76-how-it-runs-problems")
        App.back()
    }

    // ---- Android TV and large windows ("tv"): a 1920x1080 screen driven only by a remote's keys ------------------------

    /** A remote's key pressed and let go, through Android's own input as a real remote's would come; held for `hold` ms. */
    private suspend fun remote(code: Int, hold: Long = 0) {
        fun event(action: Int, down: Long) = android.view.KeyEvent(down, android.os.SystemClock.uptimeMillis(), action, code, 0, 0,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_DPAD)
        val sent = withContext(Dispatchers.Default) {
            runCatching {
                val input = android.app.Instrumentation()
                val down = android.os.SystemClock.uptimeMillis()
                input.sendKeySync(event(android.view.KeyEvent.ACTION_DOWN, down))
                if (hold > 0) Thread.sleep(hold)
                input.sendKeySync(event(android.view.KeyEvent.ACTION_UP, down))
            }.onFailure { if (!remoteSaid) { remoteSaid = true; say("keys can't go through Android's input from inside the app: handed to the window, as a real key reaches it") } }.isSuccess
        }
        // Back, from a real remote, goes from Android's input straight to the app's back callbacks, not through its keys.
        if (!sent && code == android.view.KeyEvent.KEYCODE_BACK) (screen as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
        else if (!sent) screen?.let { window ->
            // As Android does with a real key: out of thinking in touches, so the focus can be moved and shown.
            if (window.window.decorView.isInTouchMode) window.window.decorView.requestFocusFromTouch()
            val down = android.os.SystemClock.uptimeMillis()
            window.dispatchKeyEvent(event(android.view.KeyEvent.ACTION_DOWN, down))
            window.dispatchKeyEvent(event(android.view.KeyEvent.ACTION_UP, down))
        }
        delay(500)
    }
    private var remoteSaid = false

    /** The words in and under the place that has the focus, or null when nothing has it. */
    private fun focused(): List<String>? {
        val node = nodes().lastOrNull { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Focused) == true } ?: return null
        fun words(n: androidx.compose.ui.semantics.SemanticsNode): List<String> = wordsOf(n) + n.children.flatMap(::words)
        return words(node)
    }

    /** Presses each key in turn, up to `most` times each, until the place with the focus shows exactly `label`. */
    private suspend fun seek(label: String, keys: List<Int>, most: Int = 8): Boolean {
        for (key in keys) repeat(most) {
            if (focused()?.contains(label) == true) return true
            remote(key)
        }
        return focused()?.contains(label) == true
    }

    private fun windowSize() = screen?.window?.decorView?.let { it.width to it.height }

    /** The game's picture as large as the window lets it be, wholly inside it. */
    private fun fits(): Boolean {
        val (w, h) = windowSize() ?: return false
        val at = placed() ?: return false
        return at[0] >= -2 && at[1] >= -2 && at[0] + at[2] <= w + 2 && at[1] + at[3] <= h + 2 && (at[2] >= w * 0.9f || at[3] >= h * 0.9f)
    }

    /** The pause menu's Exit game, and Exit on the question that follows, reached with the d-pad alone. */
    private suspend fun exitByRemote(where: String) {
        remote(android.view.KeyEvent.KEYCODE_BACK)
        check("Back pauses the game ($where)", wait(5) { Session.paused })
        val reached = seek("Exit game", listOf(android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        check("the d-pad reaches Exit game ($where)", reached, focused())
        if (reached) {
            remote(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            check("Exit game asks first, with Keep playing chosen ($where)", wait(5) { focused()?.contains("Keep playing") == true }, focused())
            remote(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
            check("and the d-pad moves to Exit ($where)", focused()?.contains("Exit") == true, focused())
            remote(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        }
        check("the game closes ($where)", wait(10) { App.playing == null }, Session.stage)
        if (App.playing != null) leave()
        delay(1500)
    }

    /**
     * The tv part: on a 1920x1080 sideways screen at a TV's density, the library, a game, its pause menu and back, a game's
     * page and Settings, all with a remote's keys only; the window made smaller and upright mid-game (as a Chromebook's
     * window may be) and back; then home screen shortcuts: the app icon's recent games, one opened while the app is open,
     * one replacing a game being played, one whose game is gone, and one starting the app from cold ("tv-cold").
     */
    private suspend fun tv() {
        library()
        val context = KestrelApp.context
        val nes = Library.games.firstOrNull { it.fileName == "selftest.nes" } ?: return check("the NES test program is there", false)
        val snes = Library.games.firstOrNull { it.fileName == "selftest.sfc" } ?: return check("the Super NES test program is there", false)
        val size = windowSize()
        say("the window is ${size?.first}x${size?.second} at ${context.resources.displayMetrics.densityDpi} dpi; touch screen: " +
            context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN))
        check("the window is sideways, as a TV's", size != null && size.first > size.second, size)
        // Only the NES test program played, so the controller layout opens on Recent with it first.
        Library.markPlayed(nes.id)
        App.pages.clear(); App.quickMenu = false
        delay(2500)
        App.controller = false
        remote(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        check("a remote's first press turns on the controller's layout", wait(3) { App.controller })
        check("and lights a game", wait(3) { focused()?.any { it == nes.title } == true }, focused()?.take(3))
        shot("80-tv-home")
        // Up to the consoles and the bar, and back down to the games.
        remote(android.view.KeyEvent.KEYCODE_DPAD_UP)
        check("up from the games reaches the consoles", focused()?.any { it == "Recent" || it == "All" || it == "Recently added" } == true, focused()?.take(3))
        shot("80-tv-tabs")
        val settings = seek("Settings", listOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_RIGHT), 8)
        check("the d-pad reaches Settings in the bar", settings, focused()?.take(3))
        if (settings) {
            remote(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            check("Settings opens", wait(3) { App.pages.lastOrNull() == Page.Settings }, App.pages.lastOrNull())
            delay(1200)
            repeat(3) { remote(android.view.KeyEvent.KEYCODE_DPAD_DOWN) }
            check("Settings has a place lit", focused() != null, focused()?.take(3))
            shot("81-tv-settings")
            remote(android.view.KeyEvent.KEYCODE_BACK)
            check("Back closes Settings", wait(3) { App.pages.isEmpty() }, App.pages.lastOrNull())
            delay(1500)
        }
        App.pages.clear()
        val back = seek(nes.title, listOf(android.view.KeyEvent.KEYCODE_DPAD_DOWN), 4)
        check("down again reaches the game", back, focused()?.take(3))
        // Its page, and Play there.
        remote(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        check("the middle button opens the game's page", wait(3) { App.pages.lastOrNull() == Page.GameDetails(nes.id) }, App.pages.lastOrNull())
        delay(2000)
        check("its Play button is lit", focused()?.any { it == "Play" || it == "Continue" } == true, focused()?.take(3))
        shot("82-tv-game-page")
        remote(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        check("and plays it", wait(20) { App.playing != null && Session.stage != Session.Stage.Loading } && App.playing?.id == nes.id &&
            Session.stage == Session.Stage.Playing, App.playing?.title ?: Session.problem)
        if (App.playing == null) return
        delay(2000)
        check("the game shows on the TV, as large as fits", fits() && blue(middle()), "${placed()?.toList()} #%06X".format(middle()))
        shot("83-tv-game")
        // Chromebook windows: smaller, then upright, then the TV's size again, mid-game.
        for ((w, h) in listOf(1280 to 800, 1080 to 1920, 1920 to 1080)) {
            say("SIZE ${w}x$h")
            check("the window becomes ${w}x$h", wait(15) { windowSize()?.let { (a, b) -> (a > b) == (w > h) && kotlin.math.abs(a - w) < w / 5 } == true }, windowSize())
            delay(2500)
            check("the game goes on at ${w}x$h, its picture inside the window", Session.stage == Session.Stage.Playing && fits() && blue(middle()),
                "${placed()?.toList()} in ${windowSize()}")
            shot("84-tv-window-${w}x$h")
        }
        remote(android.view.KeyEvent.KEYCODE_BACK)
        check("Back pauses the game", wait(5) { Session.paused })
        check("the pause menu has a place lit", focused() != null, focused()?.take(3))
        shot("85-tv-pause")
        repeat(2) { remote(android.view.KeyEvent.KEYCODE_DPAD_DOWN); say("pause menu, down: ${focused()?.take(3)}") }
        check("the d-pad moves through the pause menu", focused() != null, focused()?.take(3))
        shot("86-tv-pause-moved")
        remote(android.view.KeyEvent.KEYCODE_BACK)
        check("Back again goes on with the game", wait(5) { !Session.paused })
        delay(1000)
        exitByRemote("on the TV")
        check("the game's page again after the game, with a place lit", App.pages.lastOrNull() == Page.GameDetails(nes.id) && wait(5) { focused() != null },
            "${App.pages.lastOrNull()} ${focused()?.take(3)}")
        shot("87-tv-page-after")
        remote(android.view.KeyEvent.KEYCODE_BACK)
        check("Back closes the game's page", wait(3) { App.pages.isEmpty() }, App.pages.lastOrNull())
        check("and the game is lit again", wait(5) { focused()?.any { it == nes.title } == true }, focused()?.take(3))
        App.pages.clear()

        // Home screen shortcuts.
        val pins = com.samgoldsteinm.kestrellab.library.HomeShortcuts.canPin(context)
        say("this launcher ${if (pins) "takes" else "doesn't take"} shortcuts from apps, so Add to Home Screen ${if (pins) "shows" else "is left out"}")
        check("holding the app's icon offers the game just played", wait(10) {
            androidx.core.content.pm.ShortcutManagerCompat.getDynamicShortcuts(context).any { it.id == com.samgoldsteinm.kestrellab.library.HomeShortcuts.shortcutId(nes) }
        }, androidx.core.content.pm.ShortcutManagerCompat.getDynamicShortcuts(context).map { it.shortLabel })
        val from = screen ?: return check("the window is there", false)
        from.startActivity(com.samgoldsteinm.kestrellab.library.HomeShortcuts.intent(from, snes))
        check("a shortcut opened while the app is open starts its game", wait(20) { App.playing?.id == snes.id && Session.stage == Session.Stage.Playing },
            App.playing?.title ?: App.notice)
        delay(2000)
        shot("88-shortcut-warm")
        from.startActivity(com.samgoldsteinm.kestrellab.library.HomeShortcuts.intent(from, nes))
        check("another game's shortcut closes the game being played, keeping its place, and starts its own",
            wait(25) { App.playing?.id == nes.id && Session.stage == Session.Stage.Playing } && SaveStates.automatic(snes.id) != null, App.playing?.title ?: App.notice)
        delay(1500)
        leave()
        from.startActivity(android.content.Intent(from, GameShortcutDoor::class.java).setAction(com.samgoldsteinm.kestrellab.library.HomeShortcuts.ACTION)
            .putExtra(com.samgoldsteinm.kestrellab.library.HomeShortcuts.GAME, "gone/Long Gone.nes")
            .putExtra(com.samgoldsteinm.kestrellab.library.HomeShortcuts.FILE, "Long Gone.nes")
            .putExtra(com.samgoldsteinm.kestrellab.library.HomeShortcuts.SYSTEM, "nes"))
        check("a shortcut to a game no longer in the library says so, and the library shows", wait(10) { App.notice?.contains("no longer in the library") == true } &&
            App.playing == null && App.pages.isEmpty(), App.notice)
        shot("89-shortcut-gone")
        // From cold: the app ends, and the shortcut starts it again.
        File(KestrelApp.context.filesDir, NEXT).writeText("tv-cold\n$failures")
        say("SIZE 1920x1080")
        say("the app ends and a shortcut starts it again")
        delay(1500)
        context.startActivity(com.samgoldsteinm.kestrellab.library.HomeShortcuts.intent(context, nes).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        Runtime.getRuntime().exit(0)
    }

    /** After the tv part ended the app: started again by the NES test program's shortcut alone. */
    private suspend fun tvCold() {
        check("a shortcut starts its game when the app wasn't running",
            wait(40) { App.playing?.fileName == "selftest.nes" && Session.stage == Session.Stage.Playing }, App.playing?.title ?: App.notice)
        delay(2000)
        check("and it shows", blue(middle()), "#%06X".format(middle()))
        shot("90-shortcut-cold")
        remote(android.view.KeyEvent.KEYCODE_BACK)
        check("Back pauses it", wait(5) { Session.paused })
        leave()
    }

    /** The screen turned upright, as on a phone. */
    private suspend fun upright() {
        wait(20) { Library.games.isNotEmpty() }
        delay(3000)
        shot("30-phone-home")
        swipe(0.2f); shot("30-phone-scrolled")
        repeat(2) { swipe(-0.5f) }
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
        fullView("tall")
        daisyButtons("phone")
    }
}

class TestCloud : TestFolder()

open class TestFolder : DocumentsProvider() {
    companion object {
        /** The names of the files opened, to see that none is without need. */
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        private val root get() = File(KestrelApp.context.filesDir, "selftest")
        private val names = listOf("Amber Circuit", "Bright Harbor", "Copper Wings", "Distant Orchard", "Ember Trail", "Falling Lanterns",
            "Glass Canyon", "Hollow Tide", "Iron Meadow", "Juniper Gate", "Kite Season", "Lantern Keep", "Moss & Stone", "Night Ferry",
            "Open Water", "Paper Kingdom", "Quiet Engine", "River Signal")
        /** Free games by their makers, by name only: the test programs under them, to see a real cover being found. */
        private val known = listOf("nes" to "Nova the Squirrel (World) (Aftermarket) (Unl)", "nes" to "Micro Mages (World) (Aftermarket) (Unl)")
        var expected = 0
            private set

        fun fill() {
            val assets = KestrelApp.context.assets
            root.deleteRecursively()
            File(root, "More/Deeper").mkdirs()
            fun copy(name: String) {
                val inside = assets.list("selftest/$name").orEmpty()
                if (inside.isEmpty()) File(root, name).writeBytes(assets.open("selftest/$name").use { it.readBytes() })
                else { File(root, name).mkdirs(); inside.forEach { copy("$name/$it") } }
            }
            assets.list("selftest")!!.forEach(::copy)
            // The stand-ins for system files have names of their own, and are not games.
            val all = root.walk().filter { it.isFile && it.name.startsWith("selftest") }.toList()
            val programs = listOf("nes", "sfc", "gb", "gba", "md").map { ending -> "selftest.$ending" to File(root, "selftest.$ending").readBytes() }
            // A .m3u is one game, whatever its discs are called.
            expected = all.size + root.walk().count { it.isFile && it.name.endsWith(".m3u") } + 1 + names.size + known.size + 1 +
                root.walk().count { it.isFile && it.parentFile?.name == "Arcade" }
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
    override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        opened += id.substringAfterLast('/')
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.MODE_READ_ONLY)
    }
}

/** A file's bytes, or none while it is being replaced. */
private fun bytesOf(file: File): ByteArray = runCatching { file.readBytes() }.getOrDefault(ByteArray(0))
