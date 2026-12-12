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
    external fun viewport(left: Int, top: Int, right: Int, bottom: Int, smooth: Boolean,
                          shape: Float, cover: Boolean, effect: Int, unlit: Boolean, twoScreens: Boolean)
    /** Milliseconds of sound kept ready; 0 is automatic. */
    external fun latency(value: Int)
    /** Frames played ahead out of sight. */
    external fun ahead(value: Int)
    /** Since the last call: 1 run-ahead went from two frames to one, 2 it was too slow, 3 and 4 the game can't use it. */
    external fun aheadNews(): Int
    /** Whether going back to a state and playing on gives the same game: 1 yes, 0 no, -1 no states. */
    external fun exact(frames: Int): Int
    /** What each player's two motors should do, eight bits each, player 1's strong one lowest. */
    external fun rumble(): Long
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
