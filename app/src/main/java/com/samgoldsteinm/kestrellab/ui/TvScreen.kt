package com.samgoldsteinm.kestrellab.ui

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.samgoldsteinm.kestrellab.emulation.Session
import com.samgoldsteinm.kestrellab.library.GameSystem

/**
 * A second screen: a TV or monitor on a cable, or a wireless display. While one is connected the game is shown there,
 * the whole of it, and this device keeps the touch buttons. Not for consoles with a touch screen of their own (DS,
 * 3DS), which need the picture under the player's finger.
 */
object TvScreen {
    var display by mutableStateOf<Display?>(null)
        private set
    private var watching = false

    fun watch(context: Context) {
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        fun look() { display = manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull() }
        look()
        if (watching) return
        watching = true
        manager.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = look()
            override fun onDisplayRemoved(id: Int) = look()
            override fun onDisplayChanged(id: Int) = look()
        }, null)
    }

    fun suits(system: GameSystem) = !system.twoScreens
}

/** The game on the second screen, for as long as it is connected. */
@Composable
fun TvPicture(display: Display) {
    val activity = LocalContext.current as Activity
    DisposableEffect(display) {
        val shown = object : Presentation(activity, display) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                setContentView(SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Session.surface(holder.surface)
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            Session.area(Rect(0, 0, width, height), false)
                            Session.applyArea()
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) = Session.drop(holder.surface)
                    })
                })
            }
        }
        runCatching { shown.show() }
        onDispose { runCatching { shown.dismiss() } }
    }
}
