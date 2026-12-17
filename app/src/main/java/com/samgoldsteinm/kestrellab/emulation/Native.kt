package com.samgoldsteinm.kestrellab.emulation

import android.view.Surface

/** The native host (cpp/host.cpp): one game at a time, on a thread of its own. Use it through Session. */
object Native {
    init { System.loadLibrary("kestrelhost") }

    /** Null when the game started, else what went wrong, in words for the player. It starts paused. */
    external fun start(core: String, data: ByteArray, path: String, system: String, saves: String, battery: String,
                       content: String, options: Array<String>, room: Boolean): String?
    external fun stop()
    external fun surface(surface: Surface?)
    /** `zoom`, `dx` and `dy`: the player's Adjust picture, `dx` and `dy` in shares of the space. `glow`: ambient glow. */
    external fun viewport(left: Int, top: Int, right: Int, bottom: Int, smooth: Boolean,
                          shape: Float, cover: Boolean, effect: Int, unlit: Boolean, twoScreens: Boolean,
                          zoom: Float, dx: Float, dy: Float, glow: Boolean)
    /** Pieces of the picture in places of their own (an imported skin's two DS screens), eight numbers each; null for none. */
    external fun pieces(values: FloatArray?)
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
    /** The cheats that are on, in the way this console's emulator takes them (CheatWay's number, Cheats.kt): codes, or
     *  numbers. How many it took; -1 when it takes none that way. */
    external fun cheats(way: Int, codes: Array<String>, words: IntArray): Int
    /** What the online cheat lists know the game by: a 3DS title ID, or a GameCube or Wii disc ID and revision
     *  ("GXXE01 1"); empty when there is none. */
    external fun cheatId(): String
    /** An option changed while the game runs. Only some emulators look at one again. */
    external fun option(key: String, value: String)
    /** Sets (or, with null, unsets) an environment variable where the emulators read it, which Os.setenv doesn't reach on a
     *  device that runs ARM code by translation. */
    external fun env(name: String, value: String?)
    /** That variable as the emulators read it, or null. */
    external fun envValue(name: String): String?
    external fun reset()
    external fun speed(value: Float)
    external fun volume(value: Float)
    external fun input(port: Int, buttons: Int, lx: Int, ly: Int, rx: Int, ry: Int)
    /** A finger on the picture, in screen pixels: the DS's lower screen. */
    external fun pointer(x: Float, y: Float, down: Boolean)
    /** Where a phone points, from 0 to 1 across the picture and down it. */
    external fun aim(x: Float, y: Float)
    external fun save(path: String): Boolean
    external fun load(path: String): Boolean
    external fun picture(): IntArray?
    /** A screen effect's fragment shader, as host.cpp builds it (1 to 6, ScreenEffect's order); null for none. In effect_source.cpp. */
    external fun effectSource(which: Int): String?
    /** How many moments to keep for rewinding, one every 15 frames, and one picture for every so many; 0 for none. */
    external fun remember(limit: Int, pictureEvery: Int)
    /**
     * How often a moment is kept for rewinding, in frames (15 unless set). Where `most` is larger, keeping one that takes
     * more than `budget` frames three times over halves how often, down to one every `most` frames, before rewind turns
     * itself off; `largest` is the largest state kept, in megabytes (20 unless set).
     */
    external fun rewindPace(every: Int, most: Int, budget: Float, largest: Int)
    /** Why there are none (0 no reason, 1 it slowed the game, 2 the game has no states, 3 off), the frame the game is at,
     * then the frame of every moment, oldest first. */
    external fun moments(): IntArray?
    /** A moment's small picture, as `picture` gives it. */
    external fun momentPicture(index: Int): IntArray?
    /** Plays on from that moment. */
    external fun goBack(index: Int): Boolean
    external fun frames(): Long
    /** The pace the game loop keeps: 2 runs two of the console's frames in the time of one (an online room keeps 1). */
    external fun pace(): Float
    /** The console's own speed, in frames a second. */
    external fun rate(): Float
    /** Battery saver: about half the pictures shown of a 50 or 60 a second game; every frame is still made. */
    external fun cap(on: Boolean)
    /** How many pictures the game loop has shown, for the self-test. */
    external fun shown(): Long
    /** The game's picture's shape, width over height, as it is turned. */
    external fun aspect(): Float

    // ---- The replay (Replay.kt) ----

    /** The picture drawn into the video encoder's surface too, `width` by `height`, and the sound copied; null stops both. */
    external fun record(surface: android.view.Surface?, width: Int, height: Int): Boolean
    /** The sound copied since the last call, two 16-bit samples a frame, at [recordRate]: how many frames. */
    external fun recordSound(into: ShortArray): Int
    external fun recordRate(): Int
    /** The self-test: the middle pixel last drawn for the encoder as 0xRRGGBB (-1 before any), and a look at the next. */
    external fun recordProbe(): Int
    /** The replay's clock, in seconds: the device's (System.nanoTime's), without the time the game was paused. */
    external fun recordClock(): Double
    external fun shaderProblems(): Int
    external fun memoryPiece(index: Int, count: Int): ByteArray?
    external fun aimRaw(x: Float, y: Float)
    external fun pointerReach(cx: Float, cy: Float, rx: Float, ry: Float)
    external fun onPicture(x: Float, y: Float): FloatArray?
    /** A game on several discs: how many, and which is in (from 0). Null for one disc, or an emulator that can't change them. */
    external fun discs(): IntArray?
    /** The next disc in: its number from 0, or -1 when it couldn't be changed. */
    external fun nextDisc(): Int
    external fun saveRam(): ByteArray?
    external fun takeSaveRam(bytes: ByteArray): Boolean
    external fun raInit()
    external fun raDone(request: Long, body: ByteArray?, status: Int)
    external fun raLogin(user: String, secret: String, token: Boolean)
    external fun raLogout()
    external fun raUser(): String
    external fun raGame(console: Int)
    external fun raUserAgentClause(): String
    external fun raList(): String
    external fun raLeaderboards(): String
    external fun raFetch(board: Int, around: Boolean, count: Int)
    external fun motion(ax: Float, ay: Float, az: Float, gx: Float, gy: Float, gz: Float)
    /** One player's Wii Remote's motion (WiiMotion), in Dolphin's axes: g, then radians a second. */
    external fun motionAt(port: Int, ax: Float, ay: Float, az: Float, gx: Float, gy: Float, gz: Float)
    /** Which players' Wii Remotes move by sensors (bit n is port n): Dolphin asks as each port's controller is set. */
    external fun moving(mask: Int)
    /** A player's controller again while the game runs (the Wii's MotionPlus and sensors); never in a room. */
    external fun device(port: Int, device: Int)
    /** For the self-test: each port's controller, the moving ports, how often the sensors were read, the pointer x, y and held. */
    external fun inputState(): IntArray?
    /** `count` 2352-byte sectors of a CHD CD image from frame `first` (cpp/chd_sectors.cpp), or null. The descriptor stays the caller's. */
    external fun chdSectors(fd: Int, first: Int, count: Int): ByteArray?
    /** The loudest sample played so far, for the self-test. */
    external fun peak(): Int
    external fun coreName(): String
    /** Opens the file the emulator's log lines go to (AppLog), once. */
    external fun logOpen(path: String)
    /** A home computer's key (a libretro RETROK code), down or up. */
    external fun key(code: Int, down: Boolean)

    // ---- Online play ----

    /** From now on `room` decides when a frame runs and what is pressed; null to play on alone. */
    external fun room(room: Room?)
    /** The game as it is now, and back to one; null or false when the emulator can't. */
    external fun state(): ByteArray?
    external fun takeState(state: ByteArray): Boolean
    /** A frame without picture, sound or buttons. */
    external fun runQuietly()
    /** The online test (docs/online-cores.md): five ints a player a frame, buttons and four axes; a state and the console's
     *  memory after every 120 frames. */
    external fun recorded(pads: IntArray, players: Int): Array<ByteArray>?
    /** Every option of the emulator as the game runs with it: key, value, key, value. */
    external fun options(): Array<String>

    // ---- The link cable (LinkCable.kt, cores/patches/mgba-0002) ----

    /** Plugs the Game Boy's link cable in or pulls it out. False when this game's emulator has none. */
    external fun link(on: Boolean): Boolean
    /** The other device's bytes, in order. */
    external fun linkGive(bytes: ByteArray)
    /** This game's bytes for the other device, waiting up to `wait` milliseconds for one; null when there are none. */
    external fun linkTake(wait: Int): ByteArray?
    /** The PlayStation Vita emulator installs one of the player's own update files (.PUP) into its folder: 0 when done. */
    external fun installVitaPup(pup: String, system: String): Int
    /** The 3DS emulator installs a decrypted .cia (a game's update or DLC) into a game's folder: its status, 0 when done. */
    external fun installAzaharCia(user: String, cia: String, progress: com.samgoldsteinm.kestrellab.library.N3dsCrypto.Progress?): Int
}

/** Asked on the game's own thread, so nothing here may wait. Only there may it use Native's state, takeState and runQuietly. */
interface Room {
    /** 0 wait, 1 run a frame, 2 run one and ask again at once, to catch up. */
    fun before(): Int
    /** Everyone's buttons for that frame, five numbers a port: buttons, left x and y, right x and y. */
    fun pads(into: IntArray)
    fun after()
}
