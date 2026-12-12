package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem

/** Playing with friends by room code (docs/netplay.md). */
object OnlinePlay {
    /**
     * The consoles whose emulator is built from the same source with the same patches here, on the iPhone and on
     * Windows, so that all of them run the same frames. Their names on the wire are the core's library.
     */
    val systems = setOf(GameSystem.Nes, GameSystem.Snes, GameSystem.Genesis, GameSystem.GameBoy, GameSystem.GameBoyColor, GameSystem.GameBoyAdvance,
        GameSystem.Sg1000, GameSystem.MasterSystem, GameSystem.GameGear, GameSystem.PcEngine, GameSystem.NeoGeoPocket, GameSystem.WonderSwan,
        GameSystem.Lynx, GameSystem.VirtualBoy, GameSystem.Atari7800)
}
