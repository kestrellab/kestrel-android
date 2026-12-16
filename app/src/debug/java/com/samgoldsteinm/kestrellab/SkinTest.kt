package com.samgoldsteinm.kestrellab

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.samgoldsteinm.kestrellab.emulation.DeltaAction
import com.samgoldsteinm.kestrellab.emulation.DeltaItem
import com.samgoldsteinm.kestrellab.emulation.DeltaSkins
import com.samgoldsteinm.kestrellab.emulation.DeltaTarget
import com.samgoldsteinm.kestrellab.emulation.Native
import com.samgoldsteinm.kestrellab.emulation.Pad
import com.samgoldsteinm.kestrellab.emulation.Pads
import com.samgoldsteinm.kestrellab.emulation.SaveStates
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.emulation.SkinRect
import com.samgoldsteinm.kestrellab.library.Game
import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.Library
import com.samgoldsteinm.kestrellab.ui.DeltaPlaced
import com.samgoldsteinm.kestrellab.ui.SkinImages
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

/**
 * The self-test's "skins" part: imported controller skins (emulation/DeltaSkins.kt, ui/DeltaSkinPad.kt) with skins of our
 * own (tools/make_test_skin.py): importing, refusing broken files and a .manicskin that isn't made like one, the picker,
 * the skin drawn upright (PNG) and sideways (PDF), its items pressing the right buttons and doing their actions, the
 * picture where the skin puts it, the DS's two screens apart, a game's own choice, and the fallback to Kestrel's own
 * buttons where a skin has no layout for the way the device is held.
 */
object SkinTest {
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

    private fun send(action: Int, x: Float, y: Float, began: Long) {
        val event = MotionEvent.obtain(began, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        screen.window.decorView.dispatchTouchEvent(event)
        event.recycle()
    }

    /** A finger held at (x, y) in the window while `during` looks, then lifted; what `during` said. */
    private suspend fun <T> hold(x: Float, y: Float, during: suspend () -> T): T {
        val began = android.os.SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, x, y, began)
        delay(400)
        val seen = during()
        send(MotionEvent.ACTION_UP, x, y, began)
        delay(400)
        return seen
    }

    private suspend fun tap(x: Float, y: Float) = hold(x, y) {}

    private suspend fun press(label: String): Boolean {
        val node = nodes().lastOrNull { node -> words(node).any { it == label } } ?: return false
        val box = node.boundsInWindow
        tap(box.center.x, box.center.y)
        delay(500)
        return true
    }

    private fun asset(name: String): File {
        val file = File(KestrelApp.context.cacheDir, "skintest/$name")
        file.parentFile?.mkdirs()
        KestrelApp.context.assets.open("skins/$name").use { input -> file.outputStream().use { input.copyTo(it) } }
        return file
    }

    private fun folders() = File(KestrelApp.context.filesDir, "skins").listFiles()?.size ?: 0

    private suspend fun turn(orientation: Int) {
        screen.requestedOrientation = orientation
        delay(3000)
    }

    private suspend fun play(game: Game): Boolean {
        Session.play(game, fresh = true)
        if (!wait(60) { Session.stage != Session.Stage.Loading } || Session.stage != Session.Stage.Playing) {
            check("${game.system.label} starts for its skin", false, Session.problem)
            return false
        }
        delay(3000)
        return true
    }

    private suspend fun leave() {
        Session.leave()
        delay(1800)
    }

    /** Where the host drew the picture (or the touch screen's piece), from Native.onPicture. */
    private fun placed(): FloatArray? {
        val a = Native.onPicture(0f, 0f) ?: return null
        val b = Native.onPicture(1f, 1f) ?: return null
        val w = 1f / (b[0] - a[0])
        val h = 1f / (b[1] - a[1])
        return floatArrayOf(-a[0] * w, -a[1] * h, w, h)
    }

    /** What the game's surface shows, as the screen has it. */
    private suspend fun surface(): Pair<Bitmap, IntArray>? {
        fun find(view: View): SurfaceView? = view as? SurfaceView ?: (view as? ViewGroup)?.let { group ->
            (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
        val view = find(screen.window.decorView) ?: return null
        if (view.width <= 0 || view.height <= 0) return null
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val ok = suspendCancellableCoroutine { done ->
            PixelCopy.request(view, bitmap, { result -> done.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        }
        val at = IntArray(2).also { view.getLocationInWindow(it) }
        return if (ok) bitmap to at else null
    }

    private fun blue(colour: Int) = (colour and 255) > 150 && (colour shr 16 and 255) < 100

    private fun centre(placed: DeltaPlaced, item: DeltaItem): Pair<Float, Float> = placed.place(item.frame).let { it.cx to it.cy }

    private fun item(placed: DeltaPlaced, test: (DeltaTarget) -> Boolean) = placed.layout.items.firstOrNull { test(it.target) }

    private val buttons get() = Pads.first[0]

    suspend fun run(activity: Activity): Int {
        failures = 0
        screen = activity
        DeltaSkins.load()
        // A run before may have left its skins.
        DeltaSkins.all.filter { it.name.startsWith("Kestrel Test") }.forEach { DeltaSkins.remove(it) }

        // ---- Importing, and refusing what isn't a skin ----
        val before = folders()
        val gba = DeltaSkins.import(Uri.fromFile(asset("test-gba.deltaskin")))
        val gbaSkin = gba.skin
        check("our own .deltaskin is imported", gbaSkin != null && DeltaSkins.all.any { it.id == gbaSkin.id }, gba.message)
        check("it is for the Game Boy Advance, with its layouts", gbaSkin?.systems == listOf(GameSystem.GameBoyAdvance) && gbaSkin.layouts.size == 5,
            gbaSkin?.layouts?.keys)
        for ((name, words) in listOf("broken.deltaskin" to "isn't one", "noinfo.deltaskin" to "no info.json", "bad.manicskin" to "isn't supported")) {
            val refused = DeltaSkins.import(Uri.fromFile(asset(name)))
            check("$name is refused with a plain sentence", refused.skin == null && words in refused.message, refused.message)
        }
        check("and nothing of them is kept", folders() == before + 1, folders())
        val manic = DeltaSkins.import(Uri.fromFile(asset("test-gba.manicskin")))
        check("a .manicskin made like a Delta skin is read", manic.skin != null, manic.message)
        manic.skin?.let { DeltaSkins.remove(it) }
        // Opened from another app, as a file manager would: imported and used for its console.
        val known = DeltaSkins.all.map { it.id }.toSet()
        check("a skin opened from another app is taken", DeltaSkins.received(Intent(Intent.ACTION_VIEW, Uri.fromFile(asset("test-ds.deltaskin")))))
        check("and used for its console", wait(10) { DeltaSkins.chosen(GameSystem.Ds)?.let { it.id !in known } == true }, DeltaSkins.chosen(GameSystem.Ds)?.name)
        val dsSkin = DeltaSkins.chosen(GameSystem.Ds)
        delay(1500)
        while (App.pages.isNotEmpty()) App.back()
        if (gbaSkin == null) return failures

        // ---- The picker ----
        App.open(Page.Skins(GameSystem.GameBoyAdvance.id)); delay(2500)
        check("Controller skins lists Kestrel's own buttons and the skin", wait(8) { shown("Kestrel's own buttons") && shown("Kestrel Test GBA") })
        shot("80-skins-picker")
        check("a tap on the skin uses it for the console", press("Kestrel Test GBA") && wait(5) { DeltaSkins.chosen(GameSystem.GameBoyAdvance)?.id == gbaSkin.id },
            DeltaSkins.chosen(GameSystem.GameBoyAdvance)?.name)
        press("Sideways"); shot("81-skins-picker-sideways")
        App.back(); delay(800)

        val gbaGame = Library.games.firstOrNull { it.system == GameSystem.GameBoyAdvance && it.fileName.startsWith("selftest") }
        val dsGame = Library.games.firstOrNull { it.system == GameSystem.Ds && it.fileName.startsWith("selftest") }
        val tablet = KestrelApp.context.resources.configuration.smallestScreenWidthDp >= 600
        if (gbaGame == null) check("the GBA test program is there", false)
        else {
            // ---- Upright ----
            turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            if (play(gbaGame)) {
                val placed = DeltaPlaced.current
                check("upright, the skin is laid out", placed != null)
                if (placed != null) {
                    check("its layout is the one for this device upright", placed.layout.key == if (tablet) "ipad.standard.portrait" else "iphone.edgeToEdge.portrait", placed.layout.key)
                    check("its picture is drawn", wait(10) { SkinImages.get(placed.skin, placed.layout.image, placed.skinW.toInt(), placed.skinH.toInt()) != null })
                    screenPlace(placed)
                    shot("82-skin-gba-upright")
                    items(placed, gbaGame)
                }
                leave()
            }
            // ---- Sideways: the PDF ----
            turn(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            if (play(gbaGame)) {
                val placed = DeltaPlaced.current
                check("sideways, the skin is laid out", placed != null)
                if (placed != null) {
                    check("its layout is the sideways one (the iPhone's, as it has no iPad one)", placed.layout.key == "iphone.edgeToEdge.landscape", placed.layout.key)
                    val art = SkinImages.get(placed.skin, placed.layout.image, placed.skinW.toInt(), placed.skinH.toInt())
                    val a = item(placed) { it == DeltaTarget.Buttons(Pad.A) }
                    val inA = if (art == null || a == null) 0 else art.getPixel(((a.frame.cx) * placed.scale).toInt().coerceIn(0, art.width - 1),
                        ((a.frame.cy) * placed.scale).toInt().coerceIn(0, art.height - 1))
                    check("its PDF is drawn at the size shown, with the A button where the skin puts it", art != null && art.width == placed.skinW.toInt() &&
                        (inA shr 16 and 255) > 180 && (inA and 255) < 110, "%08X %s".format(inA, art?.let { "${it.width}x${it.height}" }))
                    screenPlace(placed)
                    shot("83-skin-gba-sideways")
                    a?.let { val (x, y) = centre(placed, it); check("sideways, A presses A", hold(x, y) { buttons and Pad.A != 0 }, buttons) }
                    item(placed) { it is DeltaTarget.Stick }?.let { stick ->
                        val box = placed.place(stick.frame)
                        val leaned = hold(box.right - box.w * 0.05f, box.cy) { Pads.first[1] }
                        check("the thumb stick leans to the right", leaned > 16000, leaned)
                    }
                }
                leave()
            }
            // ---- A game's own choice: Kestrel's buttons for this one ----
            turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            DeltaSkins.setGameChoice(gbaGame, DeltaSkins.OWN)
            if (play(gbaGame)) {
                check("a game set to Kestrel's own buttons doesn't use the console's skin", DeltaPlaced.current == null)
                leave()
            }
            DeltaSkins.setGameChoice(gbaGame, null)
        }

        // ---- The DS: two screens apart upright, Kestrel's own buttons sideways ----
        if (dsGame == null || dsSkin == null) check("the DS test program and skin are there", false)
        else {
            turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            if (play(dsGame)) {
                val placed = DeltaPlaced.current
                val pieces = placed?.pieces
                check("upright, the DS skin places its two screens", pieces != null && pieces.size == 16)
                if (placed != null && pieces != null) {
                    val options = Native.options().toList().chunked(2).filter { it.size == 2 }.associate { it[0] to it[1] }
                    check("melonDS stacks the screens for it", options["melonds_screen_layout"] == "Top/Bottom", options["melonds_screen_layout"])
                    // The finger is read on the touch screen's piece: the whole picture made large enough that its lower
                    // half lands where the skin puts the touch screen.
                    val at = placed()
                    val touch = SkinRect(pieces[12], pieces[13], pieces[14], pieces[15])
                    check("the touch screen is read where the skin puts it", at != null && kotlin.math.abs(at[0] - (touch.x - pieces[8] * touch.w / pieces[10])) < 3 &&
                        kotlin.math.abs(at[1] - (touch.y - pieces[9] * touch.h / pieces[11])) < 3 && kotlin.math.abs(at[3] - touch.h / pieces[11]) < 3,
                        "${at?.toList()} for ${pieces.toList()}")
                    val share = Native.onPicture(touch.cx, touch.cy)
                    check("a finger in the middle of it is on the lower screen", share != null && share[1] > 0.55f && share[1] < 0.95f, share?.toList())
                    delay(2000)
                    val shown = surface()
                    if (shown == null) check("the game's surface can be read", false)
                    else {
                        val (bitmap, origin) = shown
                        fun colourAt(x: Float, y: Float) = bitmap.getPixel((x - origin[0]).toInt().coerceIn(0, bitmap.width - 1), (y - origin[1]).toInt().coerceIn(0, bitmap.height - 1))
                        val top = SkinRect(pieces[4], pieces[5], pieces[6], pieces[7])
                        val seen = listOf(colourAt(top.cx, top.cy), colourAt(touch.cx, touch.cy))
                        check("both DS screens are drawn where the skin puts them", seen.all { blue(it) }, seen.map { "#%06X".format(it and 0xFFFFFF) })
                        val between = colourAt(touch.cx, (top.bottom + touch.y) / 2)
                        check("and nothing between them", touch.y - top.bottom < 2 || (between and 0xFFFFFF) == 0, "#%06X".format(between and 0xFFFFFF))
                    }
                    shot("84-skin-ds-upright")
                }
                leave()
            }
            turn(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            if (play(dsGame)) {
                check("sideways, a skin with no sideways layout gives way to Kestrel's own buttons", DeltaPlaced.current == null)
                shot("85-skin-ds-sideways-own-buttons")
                leave()
            }
        }

        // ---- Remove ----
        DeltaSkins.remove(gbaSkin)
        check("Remove deletes the skin and its choice", DeltaSkins.all.none { it.id == gbaSkin.id } && DeltaSkins.chosen(GameSystem.GameBoyAdvance) == null &&
            !gbaSkin.folder.exists())
        dsSkin?.let { DeltaSkins.remove(it) }
        screen.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        delay(1500)
        return failures
    }

    /** The game's picture inside the place the skin gives it, as large as fits there. */
    private fun screenPlace(placed: DeltaPlaced) {
        val frame = placed.layout.screen ?: return
        val want = placed.place(frame)
        val at = placed()
        check("the game's picture is where the skin puts it", at != null && at[0] >= want.x - 2 && at[1] >= want.y - 2 && at[0] + at[2] <= want.right + 2 &&
            at[1] + at[3] <= want.bottom + 2 && (at[2] >= want.w - 3 || at[3] >= want.h - 3), "${at?.toList()} in $want")
    }

    /** Each kind of item, pressed by a finger: buttons, A+B, extended edges, the d-pad, and the actions. */
    private suspend fun items(placed: DeltaPlaced, game: Game) {
        item(placed) { it == DeltaTarget.Buttons(Pad.A) }?.let { a ->
            val (x, y) = centre(placed, a)
            check("a tap on the skin's A presses A", hold(x, y) { buttons and Pad.A != 0 }, buttons)
            check("and lets go after", buttons and Pad.A == 0, buttons)
            // Past its drawn edge, inside its extended one.
            val edge = placed.place(a.frame).right + (placed.place(a.hit).right - placed.place(a.frame).right) / 2
            check("its extended edge presses it too", hold(edge, y) { buttons and Pad.A != 0 }, buttons)
        } ?: check("the skin has an A", false)
        item(placed) { it == DeltaTarget.Buttons(Pad.A or Pad.B) }?.let { both ->
            val (x, y) = centre(placed, both)
            check("the A+B item presses both", hold(x, y) { buttons and (Pad.A or Pad.B) == Pad.A or Pad.B }, buttons)
        } ?: check("the skin has an A+B item", false)
        item(placed) { it == DeltaTarget.Dpad }?.let { pad ->
            val box = placed.place(pad.frame)
            check("the d-pad's right presses right", hold(box.right - box.w * 0.1f, box.cy) { buttons and Pad.RIGHT != 0 && buttons and Pad.LEFT == 0 }, buttons)
            check("its top presses up", hold(box.cx, box.y + box.h * 0.1f) { buttons and Pad.UP != 0 }, buttons)
        }
        fun action(which: DeltaAction) = item(placed) { it == DeltaTarget.Action(which) }
        action(DeltaAction.FastForward)?.let { fast ->
            val (x, y) = centre(placed, fast)
            check("fast forward goes fast while it is held", hold(x, y) { delay(300); Session.speed >= 2f }, Session.speed)
            check("and back to normal when it is let go", wait(3) { Session.speed == 1f }, Session.speed)
        } ?: check("the skin has a hold-to-fast-forward item", false)
        action(DeltaAction.ToggleFastForward)?.let { toggle ->
            val (x, y) = centre(placed, toggle)
            tap(x, y)
            check("fast forward on or off turns it on", Session.speed == 2f, Session.speed)
            tap(x, y)
            check("and off again", Session.speed == 1f, Session.speed)
        }
        action(DeltaAction.QuickSave)?.let { save ->
            val count = SaveStates.list(game.id).count { !it.automatic }
            val (x, y) = centre(placed, save)
            tap(x, y)
            check("quick save makes a save state", wait(10) { SaveStates.list(game.id).count { !it.automatic } > count }, count)
        }
        action(DeltaAction.QuickLoad)?.let { load ->
            val (x, y) = centre(placed, load)
            tap(x, y)
            delay(1500)
            check("quick load goes back to it, and the game plays on", Session.stage == Session.Stage.Playing && !Session.paused, Session.problem)
        }
        action(DeltaAction.Menu)?.let { menu ->
            val (x, y) = centre(placed, menu)
            tap(x, y)
            check("the skin's menu button opens the pause menu", wait(3) { Session.paused })
            shot("86-skin-pause-menu")
            Session.resume()
            delay(800)
        }
    }
}
