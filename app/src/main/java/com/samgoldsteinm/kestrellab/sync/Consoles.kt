package com.samgoldsteinm.kestrellab.sync

import com.samgoldsteinm.kestrellab.library.GameSystem
import com.samgoldsteinm.kestrellab.library.SystemFiles

/**
 * Every console the iPhone app has, by its name for it: its games and system files can be brought here before this version
 * plays them. And which console a system file belongs to.
 */
object Consoles {
    private val labels = """
        atari2600=Atari 2600|nes=NES|sg1000=SG-1000|masterSystem=Master System|snes=Super NES|pcEngine=PC Engine|genesis=Genesis
        segaCD=Sega CD|gb=Game Boy|lynx=Lynx|jaguar=Jaguar|gameGear=Game Gear|virtualBoy=Virtual Boy|gbc=Game Boy Color
        ngp=Neo Geo Pocket|wonderSwan=WonderSwan|n64=Nintendo 64|saturn=Sega Saturn|ps1=PlayStation|gba=Game Boy Advance
        ps2=PlayStation 2|gamecube=GameCube|nds=Nintendo DS|psp=PSP|wii=Wii|n3ds=Nintendo 3DS|vita=PlayStation Vita|wiiu=Wii U|xbox=Xbox|iphoneOS=iPhone OS
        dreamcast=Dreamcast|nintendoSwitch=Nintendo Switch|nintendoSwitch2=Nintendo Switch 2|arcade=Arcade|neoGeo=Neo Geo|neoGeoCD=Neo Geo CD
        intellivision=Intellivision|colecoVision=ColecoVision|atari5200=Atari 5200|atari7800=Atari 7800|pcfx=PC-FX
        pokemonMini=Pokémon Mini|msx=MSX|c64=Commodore 64|amiga=Amiga|dos=DOS|pet=Commodore PET|appleII=Apple II
        atari8bit=Atari 8-bit|vic20=VIC-20|zx81=ZX81|zxSpectrum=ZX Spectrum|x1=Sharp X1|pc98=PC-98|amstradCPC=Amstrad CPC
        plus4=Commodore Plus/4|mac=Macintosh|c128=Commodore 128|atariST=Atari ST|channelF=Channel F|odyssey2=Odyssey²
        gameAndWatch=Game & Watch|vectrex=Vectrex|superCassetteVision=Super Cassette Vision|superGrafx=SuperGrafx
        supervision=Supervision|megaDuck=Mega Duck|cd32=Amiga CD32|naomi=NAOMI|atomiswave=Atomiswave|pico8=PICO-8|tic80=TIC-80
        wasm4=WASM-4|lowResNX=LowRes NX|arduboy=Arduboy|uzebox=Uzebox|vircon32=Vircon32|lutro=Lutro|chip8=CHIP-8|cdi=CD-i
        creatiVision=CreatiVision|myVision=My Vision|vmu=VMU|hyperScan=HyperScan|playdia=Playdia|microW8=MicroW8
        gameTank=GameTank|uxn=Uxn|scummvm=ScummVM|doom=Doom|quake=Quake|wolf3d=Wolfenstein 3D|caveStory=Cave Story
        rpgMaker=RPG Maker|fmTowns=FM Towns|bbcMicro=BBC Micro|commanderX16=Commander X16|pcXT=IBM PC/XT
        p2000t=Philips P2000T|bk=Elektronika BK|enterprise=Enterprise|cassetteVision=Cassette Vision|ti83=TI-83
        dice=Discrete Arcade|doom3=Doom 3|quake2=Quake II|freeGames=Free Games|gameMusic=Game Music
    """.split('|', '\n').map { it.trim() }.filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }

    const val OTHER = "other"

    fun label(id: String) = if (id == OTHER) "Other system files" else GameSystem.of(id)?.label ?: labels[id] ?: id

    /** By name, with what fits nowhere last. */
    val order: Comparator<String> = compareBy<String> { it == OTHER }.thenBy(String.CASE_INSENSITIVE_ORDER) { label(it) }

    private val folders = mapOf("pcsx2" to "ps2", "dc" to "dreamcast", "GC" to "gamecube", "Azahar" to "n3ds", "vita" to "vita", "Cemu" to "wiiu", "Switch" to "nintendoSwitch",
        "Eden" to "nintendoSwitch", "Eglantine" to "nintendoSwitch2")
    /** The start of a file's name, in small letters. The first that fits counts. */
    private val names = listOf(
        "scph" to "ps1", "sega_101" to "saturn", "mpr-17933" to "saturn", "dc_" to "dreamcast", "gba_bios" to "gba", "syscard" to "pcEngine",
        "gexpress" to "pcEngine", "7800 bios" to "atari7800", "pcfx" to "pcfx", "msx" to "msx", "panasonicdisk" to "msx", "neocd" to "neoGeoCD",
        "naomi" to "naomi", "hod2bios" to "naomi", "f355" to "naomi", "airlbios" to "naomi", "awbios" to "atomiswave", "kick40060.cd32" to "cd32",
        "kick" to "amiga", "disksys" to "nes", "cdi" to "cdi", "vmpega" to "cdi", "ti83" to "ti83", "macii" to "mac", "iplrom" to "x1",
        "font." to "pc98", "bios.rom" to "pc98", "itf.rom" to "pc98", "sound.rom" to "pc98", "fmt_" to "fmTowns", "os12" to "bbcMicro",
        "basic2" to "bbcMicro", "dfs" to "bbcMicro", "rom.bin" to "commanderX16", "p2000" to "p2000t", "basic.bin" to "p2000t", "monit" to "bk",
        "focal" to "bk", "basic10" to "bk", "exos" to "enterprise", "exdos" to "enterprise", "128p" to "zxSpectrum", "trdos" to "zxSpectrum",
        "atari" to "atari8bit", "tos" to "atariST", "apple2" to "appleII", "disk2" to "appleII", "c52.bin" to "odyssey2", "g7400" to "odyssey2",
        "jopac" to "odyssey2", "sl90025" to "channelF",
    )

    /** Which console a system file is for, by where it is in the System folder. */
    fun of(path: String): String {
        if ('/' in path) return folders[path.substringBefore('/')] ?: OTHER
        SystemFiles.named(path)?.let { return it.system.id }
        val name = path.lowercase()
        return names.firstOrNull { name.startsWith(it.first) }?.second ?: if (name.endsWith(".zip") || name.endsWith(".chd")) "arcade" else OTHER
    }

    /** The Switch's firmware is hundreds of files that only work together: one thing to choose, taken whole. */
    const val FIRMWARE = "Switch/bis/system/Contents/registered"
    /** The iPhone's, and the Switch and Switch 2 emulators' own here (SwitchFiles). */
    private val firmwares = listOf(FIRMWARE, "Eden/firmware", "Eglantine/firmware")
    fun isFirmware(group: String) = group in firmwares
    fun group(path: String) = firmwares.firstOrNull { path.startsWith("$it/") } ?: path
    fun title(group: String) = if (group in firmwares) "Firmware" else group.substringAfterLast('/')
}
