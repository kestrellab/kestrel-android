package com.samgoldsteinm.kestrellab.library

import android.app.ActivityManager
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.samgoldsteinm.kestrellab.KestrelApp

/**
 * VICE's settings for every Commodore, as on the iPhone: keys as they are named, not where they sit; the joystick in the
 * second port, where most games read it; Select a menu key of its own, Start Return; nothing drawn over the picture.
 */
private val vice = mapOf("vice_keyboard_keymap" to "symbolic", "vice_read_vicerc" to "disabled", "vice_statusbar_startup" to "disabled",
    "vice_mapper_reset" to "---", "vice_mapper_statusbar" to "---", "vice_mapper_vkbd" to "---", "vice_mapper_select" to "RETROK_F1",
    "vice_mapper_start" to "RETROK_RETURN", "vice_floppy_write_protection" to "disabled", "vice_joyport" to "2")

/** A console's place on the iPhone app's colour arc, from teal to rose. */
private fun arc(place: Float) = 0.47f + 0.48f * place / 17f

/**
 * Every console this version plays, in release order, then the machines made for new games. `id` is the iPhone app's
 * name for it: libraries and saves moved between devices depend on the two agreeing. `core` names the emulator's library
 * (lib<core>_libretro.so).
 */
enum class GameSystem(
    val id: String,
    val label: String,
    val tag: String,
    val core: String,
    /** Endings that mean this console and no other. */
    val extensions: Set<String>,
    /** Width over height of its boxes. */
    val boxAspect: Float,
    private val hue: Float,
    /** Its folder in the libretro-thumbnails collection; empty when there is none. */
    val coverCollection: String,
    val year: Int,
    /** Emulator options set for this console; everything else stays at the core's default. */
    private val fixed: Map<String, String> = emptyMap(),
    /** False when the emulator can't keep its place. */
    val states: Boolean = true,
) {
    ChannelF("channelF", "Channel F", "CHF", "freechaf", setOf("chf"), 0.71f, arc(-0.75f), "Fairchild_-_Channel_F", 1976),
    Atari2600("atari2600", "Atari 2600", "2600", "stella", setOf("a26"), 0.71f, arc(-0.5f), "Atari_-_2600", 1977),
    Odyssey2("odyssey2", "Odyssey²", "O²", "o2em", setOf("o2"), 0.71f, arc(-0.4375f), "Magnavox_-_Odyssey2", 1978),
    Intellivision("intellivision", "Intellivision", "INTV", "freeintv", setOf("int"), 0.71f, arc(-0.375f), "Mattel_-_Intellivision", 1979),
    GameAndWatch("gameAndWatch", "Game & Watch", "G&W", "gw", setOf("mgw"), 0.78f, arc(-0.3125f), "Handheld_Electronic_Game", 1980, states = false),
    CreatiVision("creatiVision", "CreatiVision", "CRV", "jollycv", setOf("crv"), 0.71f, arc(-0.25f), "VTech_-_CreatiVision", 1981),
    ColecoVision("colecoVision", "ColecoVision", "CV", "gearcoleco", setOf("col", "cv", "ddp"), 0.71f, arc(-0.25f), "Coleco_-_ColecoVision", 1982),
    Atari5200("atari5200", "Atari 5200", "5200", "a5200", setOf("a52"), 0.71f, arc(-0.125f), "Atari_-_5200", 1982),
    Vectrex("vectrex", "Vectrex", "VEC", "vecx", setOf("vec"), 0.71f, arc(-0.0625f), "GCE_-_Vectrex", 1982),
    Nes("nes", "NES", "NES", "mesen", setOf("nes", "unf", "unif", "fds"), 0.71f, arc(0f), "Nintendo_-_Nintendo_Entertainment_System", 1983),
    Sg1000("sg1000", "SG-1000", "SG", "gearsystem", setOf("sg", "mv"), 0.71f, arc(0.3333f), "Sega_-_SG-1000", 1983,
        mapOf("gearsystem_aspect_ratio" to "4:3 DAR")),
    MyVision("myVision", "My Vision", "MYV", "jollycv", setOf("myv"), 0.71f, arc(0.5833f), "", 1983),
    SuperCassetteVision("superCassetteVision", "Super Cassette Vision", "SCV", "emuscv", setOf("cart"), 0.71f, arc(0.5f), "Epoch_-_Super_Cassette_Vision", 1984, states = false),
    MasterSystem("masterSystem", "Master System", "SMS", "gearsystem", setOf("sms"), 0.71f, arc(0.6667f), "Sega_-_Master_System_-_Mark_III", 1985,
        mapOf("gearsystem_aspect_ratio" to "4:3 DAR")),
    Atari7800("atari7800", "Atari 7800", "7800", "prosystem", setOf("a78", "cdf"), 0.71f, arc(0.8333f), "Atari_-_7800", 1986),
    PcEngine("pcEngine", "PC Engine", "PCE", "mednafen_pce_fast", setOf("pce"), 1f, arc(1.5f), "NEC_-_PC_Engine_-_TurboGrafx_16", 1987),
    Genesis("genesis", "Genesis", "GEN", "clownmdemu", setOf("md", "gen", "smd", "bin"), 0.71f, arc(2f), "Sega_-_Mega_Drive_-_Genesis", 1988),
    GameBoy("gb", "Game Boy", "GB", "mgba", setOf("gb"), 1f, arc(3f), "Nintendo_-_Game_Boy", 1989),
    Lynx("lynx", "Lynx", "LYNX", "handy", setOf("lnx", "lyx"), 0.78f, arc(3.25f), "Atari_-_Lynx", 1989),
    SuperGrafx("superGrafx", "SuperGrafx", "SGX", "mednafen_supergrafx", setOf("sgx"), 0.71f, arc(1.75f), "NEC_-_PC_Engine_SuperGrafx", 1989),
    Snes("snes", "Super NES", "SNES", "mesens", setOf("sfc", "smc", "swc", "fig"), 1.4f, arc(1f), "Nintendo_-_Super_Nintendo_Entertainment_System", 1990),
    GameGear("gameGear", "Game Gear", "GG", "gearsystem", setOf("gg"), 0.71f, arc(3.5f), "Sega_-_Game_Gear", 1990),
    NeoGeo("neoGeo", "Neo Geo", "NEO GEO", "geolith", setOf("neo"), 0.71f, arc(18f), "SNK_-_Neo_Geo", 1990, mapOf("geolith_aspect" to "4:3")),
    // A home computer: cartridges start on C-BIOS, which comes with the app; disks and tapes need the player's MSX2+ ROMs.
    Msx("msx", "MSX", "MSX", "bluemsx", setOf("mx1", "mx2"), 0.71f, arc(4.25f), "Microsoft_-_MSX", 1983,
        mapOf("bluemsx_msxtype" to "Auto")),
    // Its discs, played by the Genesis's emulator with a startup program of its own: no system file is needed.
    SegaCd("segaCD", "Sega CD", "SCD", "clownmdemu", emptySet(), 1f, arc(2.5f), "Sega_-_Mega-CD_-_Sega_CD", 1991),
    Supervision("supervision", "Supervision", "SV", "potator", setOf("sv"), 0.78f, arc(3.583f), "Watara_-_Supervision", 1992),
    Jaguar("jaguar", "Jaguar", "JAG", "virtualjaguar", setOf("j64", "jag", "abs", "cof"), 0.71f, arc(3.375f), "Atari_-_Jaguar", 1993),
    MegaDuck("megaDuck", "Mega Duck", "DUCK", "sameduck", setOf("duck"), 0.78f, arc(3.665f), "", 1993),
    // Its discs, played by the Neo Geo's emulator as a CDZ, with the player's own neocdz.zip. Geolith knows a disc by its
    // ending (.cue or .chd).
    NeoGeoCd("neoGeoCD", "Neo Geo CD", "NGCD", "geolith", emptySet(), 1f, arc(18.25f), "SNK_-_Neo_Geo_CD", 1994,
        mapOf("geolith_aspect" to "4:3", "geolith_cd_system_type" to "cdz")),
    Ps1("ps1", "PlayStation", "PS1", "pcsx_rearmed", emptySet(), 1f, arc(5f), "Sony_-_PlayStation", 1994,
        // The player's own system file when there is one, otherwise the emulator's own stand-in.
        mapOf("pcsx_rearmed_bios" to "auto")),
    Saturn("saturn", "Sega Saturn", "SAT", "mednafen_saturn", emptySet(), 0.71f, arc(5.5f), "Sega_-_Saturn", 1994),
    VirtualBoy("virtualBoy", "Virtual Boy", "VB", "mednafen_vb", setOf("vb", "vboy"), 0.71f, arc(3.75f), "Nintendo_-_Virtual_Boy", 1995,
        // One picture, in the console's red on black, rather than one for each eye.
        mapOf("vb_3dmode" to "anaglyph", "vb_anaglyph_preset" to "disabled", "vb_color_mode" to "black & red", "vb_vr" to "disabled",
            "vb_right_analog_to_digital" to "enabled")),
    N64("n64", "Nintendo 64", "N64", "mupen64plus_next", setOf("n64", "z64", "v64"), 1.4f, arc(6f), "Nintendo_-_Nintendo_64", 1996,
        mapOf("mupen64plus-cpucore" to "dynamic_recompiler", "mupen64plus-rsp-plugin" to "hle", "mupen64plus-rdp-plugin" to "gliden64",
            "mupen64plus-ThreadedRenderer" to "False", "mupen64plus-43screensize" to "640x480", "mupen64plus-alt-map" to "True")),
    GameBoyColor("gbc", "Game Boy Color", "GBC", "mgba", setOf("gbc"), 1f, arc(4f), "Nintendo_-_Game_Boy_Color", 1998),
    NeoGeoPocket("ngp", "Neo Geo Pocket", "NGP", "mednafen_ngp", setOf("ngp", "ngc", "ngpc", "npc"), 0.78f, arc(4.333f), "SNK_-_Neo_Geo_Pocket_Color", 1998),
    Dreamcast("dreamcast", "Dreamcast", "DC", "flycast", emptySet(), 1f, arc(6.5f), "Sega_-_Dreamcast", 1998,
        mapOf("reicast_internal_resolution" to "640x480", "reicast_device_port1_slot1" to "VMU", "reicast_per_content_vmus" to "All VMUs")),
    // Sega's arcade board, on the Dreamcast's emulator, with the player's own MAME sets and the board's BIOS (naomi.zip).
    Naomi("naomi", "NAOMI", "NAOMI", "flycast", emptySet(), 0.71f, arc(18.4f), "Sega_-_Naomi", 1998,
        mapOf("reicast_internal_resolution" to "640x480")),
    Vmu("vmu", "VMU", "VMU", "vemulator", setOf("vms", "dci"), 0.78f, arc(16.2f), "", 1998, states = false),
    WonderSwan("wonderSwan", "WonderSwan", "WS", "mednafen_wswan", setOf("ws", "wsc", "pc2"), 0.78f, arc(4.667f), "Bandai_-_WonderSwan_Color", 1999),
    Ps2("ps2", "PlayStation 2", "PS2", "armsx2", emptySet(), 0.71f, arc(8f), "Sony_-_PlayStation_2", 2000,
        mapOf("armsx2_renderer" to "OpenGL", "armsx2_aspect_ratio" to "Auto 4:3/3:2", "armsx2_deinterlacing" to "Automatic", "armsx2_mtvu" to "enabled",
            "armsx2_fast_boot" to "enabled", "armsx2_blending_accuracy" to "Basic", "armsx2_hw_download_mode" to "Accurate", "armsx2_ee_cycle_rate" to "100%",
            "armsx2_ee_cycle_skip" to "disabled", "armsx2_bios" to "auto", "armsx2_cheats" to "disabled")),
    GameBoyAdvance("gba", "Game Boy Advance", "GBA", "mgba", setOf("gba"), 1f, arc(7f), "Nintendo_-_Game_Boy_Advance", 2001),
    GameCube("gamecube", "GameCube", "GC", "dolphin", emptySet(), 0.71f, arc(6.75f), "Nintendo_-_GameCube", 2001,
        mapOf("dolphin_cpu_core" to "4", "dolphin_dsp_hle" to "enabled", "dolphin_renderer" to "Hardware", "dolphin_efb_scale" to "1", "dolphin_osd_enabled" to "disabled")),
    // hakuX: its own kernel, so no BIOS or hard disk image from the player. Read where it is; one game per run of the app,
    // and it can't keep a place yet.
    Xbox("xbox", "Xbox", "XBOX", "hakux", setOf("xiso"), 0.71f, arc(16.2f), "Microsoft_-_Xbox", 2001,
        mapOf("hakux_scale" to "2x", "hakux_aspect" to "Auto", "hakux_players" to "4"), states = false),
    PokemonMini("pokemonMini", "Pokémon Mini", "PM", "pokemini", setOf("min"), 0.78f, arc(7.5f), "Nintendo_-_Pokemon_Mini", 2001),
    // Sammy's, also on Flycast, with the board's BIOS (awbios.zip).
    Atomiswave("atomiswave", "Atomiswave", "AW", "flycast", emptySet(), 0.71f, arc(18.55f), "Atomiswave", 2003,
        mapOf("reicast_internal_resolution" to "640x480")),
    Ds("nds", "Nintendo DS", "DS", "melonds", setOf("nds", "dsi", "ids"), 1.1f, arc(10f), "Nintendo_-_Nintendo_DS", 2004,
        mapOf("melonds_console_mode" to "DS", "melonds_touch_mode" to "Touch", "melonds_screen_layout" to "Top/Bottom", "melonds_use_fw_settings" to "disabled")),
    Psp("psp", "PSP", "PSP", "ppsspp", emptySet(), 0.58f, arc(10.5f), "Sony_-_PlayStation_Portable", 2004,
        mapOf("ppsspp_cpu_core" to "JIT", "ppsspp_backend" to "opengl", "ppsspp_internal_resolution" to "960x544", "ppsspp_fast_memory" to "enabled",
            "ppsspp_frameskip" to "Off")),
    Wii("wii", "Wii", "WII", "dolphin", emptySet(), 0.71f, arc(9f), "Nintendo_-_Wii", 2006,
        mapOf("dolphin_cpu_core" to "4", "dolphin_dsp_hle" to "enabled", "dolphin_renderer" to "Hardware", "dolphin_efb_scale" to "1", "dolphin_osd_enabled" to "disabled", "dolphin_ir_pitch" to "35")),
    N3ds("n3ds", "Nintendo 3DS", "3DS", "azahar", emptySet(), 1.1f, arc(11f), "Nintendo_-_Nintendo_3DS", 2011,
        // Sideways the touch screen goes beside the top one (Session.applyArea), half its size.
        mapOf("citra_resolution_factor" to "2", "citra_use_cpu_jit" to "enabled", "citra_use_hw_shader" to "enabled", "citra_use_disk_shader_cache" to "enabled",
            "citra_layout_option" to "default", "citra_large_screen_proportion" to "2.00", "citra_analog_function" to "c_stick")),
    // Its games come as .vpk packages, installed into the emulator's own folder the first time; it can't keep a place yet.
    // Disc images and packages, read where they are; disc images need the player's own keys.txt. It can't keep a place yet.
    WiiU("wiiu", "Wii U", "WII U", "cemu", setOf("wua", "wux", "wud", "rpx"), 0.71f, arc(12f), "Nintendo_-_Wii_U", 2012,
        mapOf("cemu_screen_size" to "1920x1080", "cemu_view" to "TV screen"), states = false),
    // Old iPhone games (iPhone OS 2 to 4) from the player's own unencrypted .ipa files, in touchHLE's own window.
    IphoneOs("iphoneOS", "iPhone OS", "IOS", "touchhle", setOf("ipa"), 1f, arc(10.5f), "", 2008, states = false),
    Vita("vita", "PlayStation Vita", "VITA", "vita3k", setOf("vpk"), 0.71f, arc(11.5f), "Sony_-_PlayStation_Vita", 2011,
        mapOf("vita3k_resolution" to "1x (960x544)", "vita3k_touch" to "Front screen", "vita3k_confirm" to "Cross"), states = false),
    // Experimental. Eden (cores/patches/eden-0001 in the extra cores), with the player's own keys and firmware in System
    // files (SwitchFiles). Games are read where they are; it can't keep a place. Its core is for 64-bit ARM only, and is
    // in a build only when that build has it (Experimental.unavailable).
    Switch("nintendoSwitch", "Nintendo Switch", "SWITCH", "eden", setOf("nsp", "xci", "nca", "nro", "nso"), 0.67f, arc(13f), "", 2017,
        mapOf("eden_mode" to "Docked", "eden_resolution" to "1x"), states = false),
    // Experimental too: Eglantine, the same shape as Eden, with the Switch 2's own keys and firmware. Its games end as the
    // Switch's do; a folder named for the Switch 2 says which (inFolder), and the player can move a game between the two.
    // A .nup (a game with its updates and add-ons in one file) is only ever the Switch 2's.
    Switch2("nintendoSwitch2", "Nintendo Switch 2", "SWITCH 2", "eglantine", setOf("nup"), 0.67f, arc(13.5f), "", 2025,
        mapOf("eglantine_mode" to "Docked", "eglantine_resolution" to "1x"), states = false),
    // Arcade boards, on MAME (cores/build-mame.sh) with the iPhone's list of drivers: the player's own MAME 0.289 ROM sets,
    // known by their name and their ROMs' checksums (library/ArcadeSets.kt). Not a console, so after them, as on the iPhone.
    Arcade("arcade", "Arcade", "ARCADE", "mame", emptySet(), 0.71f, arc(17.5f), "MAME", 1978),
    // NEC's last console: its discs, read where they are, with the player's own pcfx.rom.
    PcFx("pcfx", "PC-FX", "PC-FX", "mednafen_pcfx", emptySet(), 1f, arc(5.25f), "NEC_-_PC-FX", 1994),

    // Home computers after the MSX, as the iPhone lists them, each with its keyboard. Endings several of them share (.dsk,
    // .tap, .d88) are in Computers, which tells them apart. VICE plays the Commodores, with the player's own ROMs.
    C64("c64", "Commodore 64", "C64", "vice_x64sc", setOf("d64", "d71", "d80", "d81", "d82", "g64", "g41", "x64", "t64", "p00", "d6z", "d7z", "d8z",
        "g6z", "g4z", "x6z", "nbz", "d2m", "d4m", "tcrt"), 0.71f, 0.11f, "Commodore_-_64", 1982, vice),
    // PUAE, on the player's own Kickstart or, without one, AROS, which it has built in.
    Amiga("amiga", "Amiga", "AMIGA", "puae", setOf("adf", "adz", "dms", "hdf", "hdz", "lha"), 0.71f, 0.145f, "Commodore_-_Amiga", 1985,
        mapOf("puae_floppy_write_redirect" to "enabled", "puae_use_whdload" to "enabled", "puae_mapper_mouse_toggle" to "---",
            "puae_mapper_statusbar" to "---", "puae_mapper_select" to "RETROK_ESCAPE", "puae_mapper_start" to "RETROK_RETURN",
            "puae_physicalmouse" to "enabled", "puae_statusbar_startup" to "disabled")),
    // DOSBox Pure: a game's zip as it is, or a disk image. No system file.
    Dos("dos", "DOS", "DOS", "dosbox_pure", setOf("dosz", "jrc", "ima", "vhd"), 0.71f, 0.18f, "DOS", 1981,
        mapOf("dosbox_pure_mouse_input" to "virtual", "dosbox_pure_voodoo_perf" to "1", "dosbox_pure_savestate" to "on",
            "dosbox_pure_auto_mapping" to "true")),
    Pet("pet", "Commodore PET", "PET", "vice_xpet", emptySet(), 0.71f, 0.0f, "Commodore_-_PET", 1977, vice + ("vice_pet_model" to "8032")),
    // AppleWin with the player's own Apple ROMs (system/applewin).
    AppleII("appleII", "Apple II", "APPLE II", "applewin", setOf("do", "po", "woz", "2mg", "2img", "hdv"), 0.71f, 0.02f, "Apple_-_II", 1977,
        mapOf("applewin_machine" to "Apple //e (enhanced)")),
    // atari800 with Altirra's free OS and BASIC built in, or the player's own.
    Atari8bit("atari8bit", "Atari 8-bit", "A8", "atari800", setOf("xfd", "atr", "dcm", "atx", "car", "xex"), 0.71f, 0.04f, "Atari_-_8-bit", 1979,
        mapOf("atari800_ntscpal" to "NTSC", "atari800_system" to "130XE (128K)", "atari800_keyboard" to "poll", "atari800_vkbd_enabled" to "disabled",
            "atari800_sioaccel" to "enabled", "atari800_cassboot" to "enabled")),
    Vic20("vic20", "VIC-20", "VIC-20", "vice_xvic", emptySet(), 0.71f, 0.058f, "Commodore_-_VIC-20", 1980,
        vice + mapOf("vice_vic20_model" to "VIC20 PAL", "vice_vic20_memory_expansions" to "auto")),
    // 81, with the ZX81's ROM, which Amstrad lets be shared. Its joystick on the first port, its keyboard on the second.
    Zx81("zx81", "ZX81", "ZX81", "81", setOf("p", "t81"), 0.71f, 0.093f, "Sinclair_-_ZX_81", 1981,
        mapOf("81_fast_load" to "enabled", "kestrel_ports" to "0x101,0x103")),
    // Fuse, with the Spectrum's ROMs built in. A Kempston joystick on the first port; its keyboard on the third.
    ZxSpectrum("zxSpectrum", "ZX Spectrum", "ZX", "fuse", setOf("z80", "rzx", "scl", "trd", "szx", "dck"), 0.71f, 0.128f, "Sinclair_-_ZX_Spectrum", 1982,
        mapOf("fuse_auto_machine" to "enabled", "fuse_auto_load" to "enabled", "fuse_fast_load" to "enabled", "fuse_display_joystick_type" to "disabled",
            "fuse_emulation_speed" to "disabled", "kestrel_ports" to "0x201,0,0x103")),
    // X Millennium, with the player's own IPL ROM (system/xmil).
    X1("x1", "Sharp X1", "X1", "x1", setOf("dx1", "2d"), 0.71f, 0.163f, "Sharp_-_X1", 1982),
    // Neko Project II kai, without fmgen or MAME's FM code.
    Pc98("pc98", "PC-98", "PC-98", "np2kai", setOf("d98", "98d", "nfd", "fdd", "thd", "nhd", "hdi"), 0.71f, 0.198f, "NEC_-_PC-98", 1982,
        mapOf("np2kai_joynp2menu" to "OFF")),
    // Caprice32, with the CPC's ROMs built in.
    AmstradCpc("amstradCPC", "Amstrad CPC", "CPC", "cap32", setOf("cdt", "cpr"), 0.71f, 0.215f, "Amstrad_-_CPC", 1984,
        mapOf("cap32_combokey" to "disabled", "cap32_statusbar" to "disabled", "cap32_autorun" to "enabled", "cap32_model" to "6128")),
    Plus4("plus4", "Commodore Plus/4", "+4", "vice_xplus4", emptySet(), 0.71f, 0.232f, "Commodore_-_Plus-4", 1984,
        vice + ("vice_plus4_model" to "PLUS4 PAL")),
    // Mini vMac as a Macintosh II, with the player's own MacII.ROM. It can't keep a place.
    Mac("mac", "Macintosh", "MAC", "minivmac", setOf("hvf"), 0.71f, 0.249f, "Apple_-_Macintosh", 1984,
        mapOf("minivmac_kbdtype" to "Callback", "minivmac_Statusbar" to "disabled"), states = false),
    C128("c128", "Commodore 128", "C128", "vice_x128", emptySet(), 0.71f, 0.266f, "Commodore_-_128", 1985,
        vice + ("vice_c128_model" to "C128 PAL")),
    // Hatari, with the player's own TOS (system/tos.img).
    AtariSt("atariST", "Atari ST", "ST", "hatari", setOf("st", "msa", "dim", "stx"), 0.71f, 0.283f, "Atari_-_ST", 1985,
        mapOf("hatari_vkbd" to "disabled", "hatari_machinetype" to "st", "hatari_floppy_write_protection" to "off", "hatari_patch_tos" to "enabled",
            "hatari_fastboot" to "enabled", "hatari_drive_leds" to "disabled")),

    Chip8("chip8", "CHIP-8", "CHIP-8", "jaxe", setOf("ch8", "sc8", "xo8"), 1f, 0.42f, "", 1977),
    Uzebox("uzebox", "Uzebox", "UZE", "uzem", setOf("uze"), 0.71f, 0.345f, "", 2008),
    Pico8("pico8", "PICO-8", "PICO-8", "fake08", setOf("p8"), 1f, 0.22f, "", 2015),
    Tic80("tic80", "TIC-80", "TIC-80", "tic80", setOf("tic"), 1f, 0.245f, "TIC-80", 2016),
    LowResNx("lowResNX", "LowRes NX", "NX", "lowresnx", setOf("nx"), 1f, 0.295f, "LowRes_NX", 2017, states = false),
    Arduboy("arduboy", "Arduboy", "ARDU", "arduous", setOf("hex", "arduboy"), 0.78f, 0.32f, "Arduboy_Inc_-_Arduboy", 2016),
    Wasm4("wasm4", "WASM-4", "WASM-4", "wasm4", setOf("wasm"), 1f, 0.27f, "WASM-4", 2021),
    MicroW8("microW8", "MicroW8", "UW8", "uw8", setOf("uw8"), 1f, 0.445f, "", 2022),
    GameTank("gameTank", "GameTank", "GT", "gametank", setOf("gtr"), 1f, 0.47f, "", 2024);

    /** Settings for the emulator, some of which depend on the player's own system files. */
    fun options(): Map<String, String> = fixed + when (this) {
        // The home console when its system file is there, otherwise the arcade machine, where Select is a coin.
        NeoGeo -> mapOf("geolith_system_type" to if (SystemFiles.has("aes.zip")) "aes" else "mvs")
        // Without the player's own file, the open-source one built into the emulator.
        Atari5200 -> mapOf("a5200_bios" to if (SystemFiles.has("5200.rom")) "official" else "internal")
        MasterSystem -> if (SystemFiles.has("bios.sms")) mapOf("gearsystem_bios_sms" to "Enabled") else emptyMap()
        GameGear -> if (SystemFiles.has("bios.gg")) mapOf("gearsystem_bios_gg" to "Enabled") else emptyMap()
        // It draws with a newer OpenGL ES than some devices have; those get its slow renderer.
        N3ds -> mapOf("citra_graphics_api" to if (KestrelApp.context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= 0x30002) "OpenGL" else "Software")
        // The player's own Kickstart, the A500's or else the A1200's; without one, AROS, built into the emulator.
        Amiga -> when {
            SystemFiles.has("kick34005.A500") -> emptyMap()
            SystemFiles.has("kick40068.A1200") -> mapOf("puae_model" to "A1200")
            else -> mapOf("puae_kickstart" to "aros")
        }
        // MAME turns upright games itself; nothing from software lists, the mouse or cheats (as the iPhone and the PC).
        Arcade -> ArcadeSets.mameOptions
        // Twice the console's own picture where there is a big screen to see it on and, going by its memory, the strength for it.
        Ps2 -> mapOf("armsx2_upscale" to if (strongTablet()) "2x" else "1x")
        else -> emptyMap()
    }

    private fun strongTablet(): Boolean {
        val context = KestrelApp.context
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return context.resources.configuration.smallestScreenWidthDp >= 600 && memory.totalMem > 7_000_000_000
    }

    /** Emulators that write files of their own under fixed names: each game gets a folder, so two never share one. */
    val ownFolder: Boolean get() = core !in setOf("mesen", "mesens", "mgba", "clownmdemu")

    /** States big enough that keeping one is felt: no rewinding, and the place is kept only on leaving. As on the iPhone. */
    val bigStates: Boolean get() = this == Arcade || this == Naomi || this == Atomiswave || this == N64 || this == Saturn || this == Dreamcast || this == Psp || this == Jaguar || this == GameCube || this == Wii || this == N3ds || this == Ps2

    /** Two screens, the lower one for touching. */
    val twoScreens: Boolean get() = this == Ds || this == N3ds

    /** Has a stick of its own: a controller's stick is then the stick, not another way to press the d-pad. */
    val hasStick: Boolean get() = this == Ps1 || this == N64 || this == Dreamcast || this == Psp || this == GameCube || this == Wii || this == N3ds || this == Ps2 || this == Vita || this == WiiU || this == Xbox || this == Switch || this == Switch2

    /** New here and not finished: marked so wherever it shows, and its core may not be in every build (Experimental). */
    val experimental: Boolean get() = this == Switch || this == Switch2

    /** A home computer: it has a keyboard, drawn on the screen when there is no real one. */
    val computer get() = this == Msx || this in Computers.systems

    /** The controller the console is told it has, in libretro's numbers: for PlayStation, the one with sticks. */
    val controller: Int? get() = if (this == Ps1) (2 shl 8) or 5 else null

    /** The console's own colours, behind games that have no cover. */
    val gradient: Brush
        get() = Brush.linearGradient(listOf(hsb(hue, 0.62f, 1f), hsb(hue + 0.07f, 0.86f, 0.50f)))
    val colour: Color get() = hsb(hue + 0.03f, 0.75f, 0.75f)

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }

        private val byExtension = entries.flatMap { system -> system.extensions.map { it to system } }.toMap()

        /** The console a file's name says it is for. PICO-8 also keeps its games inside pictures. */
        fun forName(name: String): GameSystem? =
            if (name.endsWith(".p8.png", ignoreCase = true)) Pico8 else byExtension[name.substringAfterLast('.', "").lowercase()]

        /**
         * Endings several consoles share (.bin, .rom): only the folder the player keeps them in can say which. A folder
         * named for a console counts, however it is written: "Atari 2600", "atari2600", "Magnavox - Odyssey 2 (bin)".
         */
        private val shared = listOf("channelf" to ChannelF, "2600" to Atari2600, "5200" to Atari5200, "7800" to Atari7800, "odyssey" to Odyssey2,
            "videopac" to Odyssey2, "intellivision" to Intellivision, "creativision" to CreatiVision, "coleco" to ColecoVision, "vectrex" to Vectrex,
            "sg1000" to Sg1000, "cassettevision" to SuperCassetteVision, "mastersystem" to MasterSystem, "gamegear" to GameGear,
            "supervision" to Supervision, "megaduck" to MegaDuck, "virtualboy" to VirtualBoy, "myvision" to MyVision, "vmu" to Vmu, "msx" to Msx,
            "atari8bit" to Atari8bit, "atari800" to Atari8bit, "atarixl" to Atari8bit, "atarixe" to Atari8bit)
        val sharedExtensions = setOf("bin", "rom")

        /** The consoles a .bin or .rom may be for. */
        val sharedConsoles: List<GameSystem> get() = (shared.map { it.second } + Genesis).distinct().sortedBy { it.ordinal }

        fun forFolder(folder: String): GameSystem? {
            val plain = folder.lowercase().filter { it.isLetterOrDigit() }
            return shared.firstOrNull { it.first in plain }?.second
        }

        /**
         * The console a game found by its ending belongs to, once its folder is known: the Switch 2's games end as the
         * Switch's do, so one in a folder named for the Switch 2 ("Switch 2", "switch2", "NS2") is the Switch 2's.
         */
        fun inFolder(system: GameSystem, folder: String): GameSystem {
            if (system != Switch) return system
            val plain = folder.lowercase().filter { it.isLetterOrDigit() }
            return if ("switch2" in plain || plain == "ns2" || plain.startsWith("ns2")) Switch2 else Switch
        }

        /**
         * The consoles a file with this ending may be for, beyond the one its ending names: a Switch game's may be the Switch
         * 2's, and a .dsk or .tap any of the computers that use one.
         */
        fun alsoFor(ending: String): List<GameSystem> = if (ending.lowercase() in Switch.extensions) listOf(Switch2) else Computers.choices(ending.lowercase())

        /** Games of consoles that are coming later: counted when a folder is added, so nothing goes missing silently. */
        val comingLater = setOf("32x")

        private fun hsb(h: Float, s: Float, v: Float) = Color.hsv(((h % 1f) + 1f) % 1f * 360f, s, v)
    }
}
