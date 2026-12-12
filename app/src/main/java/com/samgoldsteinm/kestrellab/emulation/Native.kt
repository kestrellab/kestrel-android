package com.samgoldsteinm.kestrellab.emulation

import android.view.Surface

/** The native host (cpp/host.cpp): one game at a time, on a thread of its own. Use it through Session. */
object Native {
    init { System.loadLibrary("kestrelhost") }

    /** Null when the game started, else what went wrong, in words for the player. It starts paused. */
    external fun start(core: String, data: ByteArray, path: String, system: String, saves: String, battery: String,
                       content: String, options: Array<String>): String?
    external fun stop()
    external fun surface(surface: Surface?)
    external fun viewport(left: Int, top: Int, right: Int, bottom: Int, smooth: Boolean)
    external fun run(on: Boolean)
    external fun reset()
    external fun speed(value: Float)
    external fun volume(value: Float)
    external fun input(port: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int)
    /** A finger on the picture, in screen pixels: the DS's lower screen. */
    external fun pointer(x: Float, y: Float, down: Boolean)
    external fun save(path: String): Boolean
    external fun load(path: String): Boolean
    external fun picture(): IntArray?
    external fun frames(): Long
    /** The console's own speed, in frames a second. */
    external fun rate(): Float
    /** The loudest sample played so far, for the self-test. */
    external fun peak(): Int
    external fun coreName(): String
}
