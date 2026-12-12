"""Writes tiny test programs of our own, one for each console, for the CI's self-test. Nothing in them comes from any
game. Usage: python tools/make_test_roms.py <folder>"""
import os
import sys


def nes() -> bytes:
    """A blue screen and a steady tone. Pressing A turns it red for good, so a save state can be told from now."""
    # iNES header: 1 x 16 KB PRG, 1 x 8 KB CHR, mapper 0, battery-backed PRG RAM.
    header = b"NES\x1a" + bytes([1, 1, 0x02, 0x00]) + bytes(8)
    prg = bytearray(16384)
    vblank = bytes([0x2C, 0x02, 0x20, 0x10, 0xFB])  # BIT $2002, BPL back to it

    def store(value, address):
        return bytes([0xA9, value, 0x8D, address & 255, address >> 8])  # LDA #value, STA address

    def backdrop(colour):
        return store(0x3F, 0x2006) + store(0, 0x2006) + store(colour, 0x2007) + store(0, 0x2006) + store(0, 0x2006)

    code = bytes([0x78, 0xD8]) + store(0, 0x2000) + store(0, 0x2001) + vblank + vblank + backdrop(0x11) + store(0x08, 0x2001)
    # The first pulse channel: half duty, full volume, about 440 Hz.
    code += store(1, 0x4015) + store(0xBF, 0x4000) + store(0, 0x4001) + store(0xFD, 0x4002) + store(0, 0x4003)
    loop = 0xC000 + len(code)
    read = store(1, 0x4016) + store(0, 0x4016) + bytes([0xAD, 0x16, 0x40, 0x29, 0x01])  # the first bit read is A
    code += read + bytes([0xF0, (-(len(read) + 2)) & 255])  # BEQ: not pressed, look again
    code += vblank + backdrop(0x16) + bytes([0x4C, loop & 255, loop >> 8])
    prg[0:len(code)] = code
    prg[0x100] = 0x40  # RTI
    prg[0x3FFA:0x4000] = bytes([0x00, 0xC1, 0x00, 0xC0, 0x00, 0xC1])  # NMI, RESET, IRQ
    assert len(code) < 0x100
    return header + bytes(prg) + bytes(8192)


def snes() -> bytes:
    rom = bytearray(32768)
    # $8000: SEI, CLC, XCE (native mode). Screen off, no layers, the first colour blue, screen on. Then a loop.
    code = bytes([0x78, 0x18, 0xFB])
    for register, value in ((0x00, 0x8F), (0x2C, 0x00), (0x21, 0x00), (0x22, 0x00), (0x22, 0x7C), (0x00, 0x0F)):
        code += bytes([0xA9, value, 0x8D, register, 0x21])  # LDA #value, STA $21xx
    code += bytes([0x80, 0xFE])  # BRA to itself
    rom[0:len(code)] = code
    rom[0x80] = 0x40  # RTI
    header = 0x7FC0
    title = b"KESTREL SELFTEST".ljust(21, b" ")
    rom[header:header + 21] = title
    rom[header + 0x15] = 0x20  # LoROM
    rom[header + 0x16] = 0x02  # ROM, RAM and battery
    rom[header + 0x17] = 0x05  # 32 KB
    rom[header + 0x18] = 0x01  # 2 KB of battery RAM
    rom[header + 0x19] = 0x01  # North America
    rom[header + 0x1A] = 0x00
    rom[header + 0x1B] = 0x00
    rom[header + 0x1C:header + 0x20] = bytes([0xFF, 0xFF, 0x00, 0x00])
    # Native vectors ($FFE4-$FFEF) and emulation vectors ($FFF4-$FFFF): all RTI except RESET.
    for offset in range(0x7FE4, 0x8000, 2):
        rom[offset:offset + 2] = bytes([0x80, 0x80])
    rom[0x7FFC:0x7FFE] = bytes([0x00, 0x80])
    checksum = sum(rom) & 0xFFFF
    rom[header + 0x1C:header + 0x20] = bytes([(checksum ^ 0xFFFF) & 0xFF, (checksum ^ 0xFFFF) >> 8, checksum & 0xFF, checksum >> 8])
    return bytes(rom)


def gb() -> bytes:
    """A 32 KB Game Boy cartridge. Instead of the boot logo in the header (Nintendo's), it ends with a GBX footer
    (the open cartridge-description format mGBA reads), which also says MBC1 with 8 KB of battery RAM."""
    rom = bytearray(32768)
    # $0100: NOP, JP $0150. $0150: a steady tone.
    rom[0x100:0x104] = bytes([0x00, 0xC3, 0x50, 0x01])
    code = bytes([0xF3])  # DI
    # Sound on, both sides, full volume; the first channel at about 440 Hz, held.
    for register, value in ((0x26, 0x80), (0x25, 0xFF), (0x24, 0x77), (0x11, 0x80), (0x12, 0xF0), (0x13, 0xD6), (0x14, 0x86)):
        code += bytes([0x3E, value, 0xE0, register])  # LD A,value; LDH (register),A
    code += bytes([0x18, 0xFE])  # JR to itself
    rom[0x150:0x150 + len(code)] = code
    rom[0x134:0x134 + 15] = b"KESTREL TEST".ljust(15, b"\0")
    rom[0x147] = 0x03  # MBC1 + RAM + battery
    rom[0x148] = 0x00  # 32 KB
    rom[0x149] = 0x02  # 8 KB RAM
    rom[0x14D] = (-sum(rom[0x134:0x14D]) - 25) & 0xFF
    gbx = bytearray(64)
    gbx[0:4] = b"MBC1"
    gbx[4] = 1  # battery
    gbx[8:12] = len(rom).to_bytes(4, "big")
    gbx[12:16] = (8192).to_bytes(4, "big")
    gbx[48:52] = (64).to_bytes(4, "big")  # footer size
    gbx[52:56] = (1).to_bytes(4, "big")  # major version
    gbx[60:64] = b"GBX!"
    return bytes(rom) + bytes(gbx)


def gba() -> bytes:
    """A 64 KB Game Boy Advance cartridge: a branch over the header to a loop, with SRAM named for save detection."""
    rom = bytearray(65536)
    rom[0:4] = (0xEA00002E).to_bytes(4, "little")  # B $080000C0
    rom[0xA0:0xAC] = b"KESTRELTEST\0"
    rom[0xAC:0xB0] = b"KTST"
    rom[0xB0:0xB2] = b"00"
    rom[0xB2] = 0x96  # fixed value
    rom[0xBD] = (-sum(rom[0xA0:0xBD]) - 0x19) & 0xFF
    # DISPCNT = 0 (screen on, no layers), the first colour blue, then B to itself.
    for i, word in enumerate((0xE3A00301, 0xE3A01000, 0xE1C010B0, 0xE3A02405, 0xE3A01B1F, 0xE1C210B0, 0xEAFFFFFE)):
        rom[0xC0 + i * 4:0xC4 + i * 4] = word.to_bytes(4, "little")
    rom[0x100:0x10C] = b"SRAM_V113\0\0\0"
    return bytes(rom)


def genesis() -> bytes:
    """Mega Drive: TMSS unlock, palette colour 0 blue, display on, background colour 0. Expected middle pixel: blue."""
    import struct
    rom = bytearray(0x20000)
    struct.pack_into(">II", rom, 0, 0x00FFFE00, 0x200)  # stack, entry
    for v in range(2, 64):
        struct.pack_into(">I", rom, v * 4, 0x300)  # every other vector: an RTE, clear of the code
    rom[0x100:0x110] = b"SEGA MEGA DRIVE "
    rom[0x120:0x150] = b"KESTREL LAB SELF TEST".ljust(0x30)
    rom[0x150:0x180] = b"KESTREL LAB SELF TEST".ljust(0x30)
    rom[0x180:0x18E] = b"GM 00000000-00"
    struct.pack_into(">II", rom, 0x1A0, 0, len(rom) - 1)
    rom[0x1F0:0x1F3] = b"JUE"
    code = bytes.fromhex(
        "23FC5345474100A14000"   # move.l #'SEGA',$A14000 (TMSS)
        "33FC800400C00004"       # move.w #$8004,$C00004 (full colour; without it colours keep only their low bit)
        "33FC814400C00004"       # move.w #$8144,$C00004 (mode 5, display on)
        "33FC870000C00004"       # move.w #$8700,$C00004 (background: palette 0 colour 0)
        "23FCC000000000C00004"   # move.l #$C0000000,$C00004 (CRAM write, address 0)
        "33FC0E0000C00000"       # move.w #$0E00,$C00000 (blue)
        "60FE")                  # bra.s *                  # bra.s *
    rom[0x200:0x200 + len(code)] = code
    rom[0x300:0x302] = bytes.fromhex("4E73")  # rte
    return bytes(rom)


def sms() -> bytes:
    """Master System: fills colour RAM with blue ($30), turns the display on and loops. VRAM is zero, so every
    background pixel is colour 0: the screen is blue."""
    rom = bytearray(32768)
    code = bytes([
        0xF3,                    # DI
        0x31, 0xF0, 0xDF,        # LD SP,$DFF0
        0x3E, 0x00, 0xD3, 0xBF,  # LD A,0 ; OUT ($BF),A
        0x3E, 0xC0, 0xD3, 0xBF,  # LD A,$C0 ; OUT ($BF),A   (colour RAM, address 0)
        0x06, 0x20,              # LD B,32
        0x3E, 0x30,              # LD A,$30 (blue)
        0xD3, 0xBE,              # loop: OUT ($BE),A
        0x10, 0xFC,              # DJNZ loop
        0x3E, 0x40, 0xD3, 0xBF,  # LD A,$40 ; OUT ($BF),A
        0x3E, 0x81, 0xD3, 0xBF,  # LD A,$81 ; OUT ($BF),A   (register 1: display on)
        0x18, 0xFE,              # JR $
    ])
    rom[0:len(code)] = code
    rom[0x7FF0:0x7FF8] = b"TMR SEGA"
    rom[0x7FFF] = 0x4C  # export Master System, 32 KB
    return bytes(rom)


def a26() -> bytes:
    """Atari 2600: 2 KB at $F800; sets the background colour to blue and loops."""
    rom = bytearray(2048)
    code = bytes([0x78, 0xD8, 0xA9, 0x84, 0x85, 0x09, 0x4C, 0x02, 0xF8])  # SEI, CLD, loop: LDA #$84, STA COLUBK, JMP loop
    rom[0:len(code)] = code
    rom[0x7FC:0x800] = bytes([0x00, 0xF8, 0x00, 0xF8])  # RESET, IRQ
    return bytes(rom)


def nds() -> bytes:
    """Nintendo DS: both 2D engines on, backdrop blue on both screens. Expected middle pixel: blue."""
    import struct

    def arm(words):
        return b"".join(struct.pack("<I", w) for w in words)

    # ldr r0,[pc,#..]/ldr r1,[pc,#..]/str|strh r1,[r0] for each (address, value), then b . ; literal pool after.
    pairs = [(0x04000304, 0x0203, False), (0x04000000, 0x00010000, False), (0x04001000, 0x00010000, False),
             (0x05000000, 0x7C00, True), (0x05000400, 0x7C00, True)]
    count = len(pairs) * 3 + 1
    words = []
    for i, (_, _, half) in enumerate(pairs):
        at = len(words)
        pool = count + i * 2
        words.append(0xE59F0000 | ((pool - at - 2) * 4))        # ldr r0, =address
        words.append(0xE59F1000 | ((pool + 1 - at - 1 - 2) * 4))  # ldr r1, =value
        words.append(0xE1C010B0 if half else 0xE5801000)      # strh/str r1, [r0]
    words.append(0xEAFFFFFE)  # b .
    for address, value, _ in pairs:
        words += [address, value]
    arm9 = arm(words)
    arm7 = arm([0xEAFFFFFE])
    # Code goes past 0x8000: below that is the secure area, which loaders treat as encrypted.
    rom = bytearray(0xC000)
    rom[0:12] = b"KESTRELTEST "
    rom[0x0C:0x10] = b"####"
    struct.pack_into("<IIII", rom, 0x20, 0x8000, 0x02000000, 0x02000000, len(arm9))
    struct.pack_into("<IIII", rom, 0x30, 0xA000, 0x02380000, 0x02380000, len(arm7))
    struct.pack_into("<I", rom, 0x80, len(rom))
    struct.pack_into("<I", rom, 0x84, 0x4000)
    rom[0x8000:0x8000 + len(arm9)] = arm9
    rom[0xA000:0xA000 + len(arm7)] = arm7
    crc = 0xFFFF  # header CRC-16 (MODBUS) over 0x000-0x15D
    for byte in rom[:0x15E]:
        crc ^= byte
        for _ in range(8):
            crc = (crc >> 1) ^ 0xA001 if crc & 1 else crc >> 1
    struct.pack_into("<H", rom, 0x15E, crc)
    return bytes(rom)


def z80_tms(ports: bool = True) -> bytes:
    """Z80 code for the TMS9918 picture chip: the display on and the border colour, which an empty screen shows, blue."""
    code = bytes([0xF3])  # DI
    # Registers 0 and 2 to 6 are zero, as a Master System's chip starts in its own mode; 1 = $C0, 7 = 4 (blue).
    for value in (0x00, 0x80, 0x00, 0x82, 0x00, 0x83, 0x00, 0x84, 0x00, 0x85, 0x00, 0x86, 0xC0, 0x81, 0x04, 0x87):
        code += bytes([0x3E, value]) + (bytes([0xD3, 0xBF]) if ports else bytes([0x32, 0x02, 0xE0]))  # LD A,value; OUT ($BF),A or LD ($E002),A
    return code + bytes([0x18, 0xFE])  # JR to itself


def padded(code: bytes, size: int, fill: int = 0) -> bytes:
    return code + bytes([fill]) * (size - len(code))


def gg() -> bytes:
    """Game Gear: as the Master System, with the colours in two bytes each."""
    code = bytes([0xF3, 0x3E, 0x00, 0xD3, 0xBF, 0x3E, 0xC0, 0xD3, 0xBF, 0x06, 0x20])
    code += bytes([0x3E, 0x00, 0xD3, 0xBE, 0x3E, 0x0F, 0xD3, 0xBE, 0x10, 0xF6])  # LD A,0; OUT; LD A,$0F; OUT; DJNZ back
    code += bytes([0x3E, 0x40, 0xD3, 0xBF, 0x3E, 0x81, 0xD3, 0xBF, 0x18, 0xFE])
    rom = bytearray(padded(code, 32768))
    rom[0x7FF0:0x7FF8] = b"TMR SEGA"
    rom[0x7FFF] = 0x7C  # international Game Gear, 32 KB
    return bytes(rom)


def pce() -> bytes:
    """PC Engine: every palette entry blue, then a loop."""
    code = bytes([0x78, 0xD4, 0xD8, 0xA9, 0xFF, 0x53, 0x01, 0x9C, 0x02, 0x04, 0x9C, 0x03, 0x04, 0xA2, 0x00, 0xA0, 0x02,  # SEI, CSH, CLD, I/O page in
                  0xA9, 0x07, 0x8D, 0x04, 0x04, 0x9C, 0x05, 0x04, 0xCA, 0xD0, 0xF5, 0x88, 0xD0, 0xF2, 0x80, 0xFE])
    rom = bytearray(padded(code, 8192))
    rom[0x100] = 0x40  # RTI
    for vector in range(0x1FF6, 0x1FFE, 2):
        rom[vector:vector + 2] = bytes([0x00, 0xE1])
    rom[0x1FFE:0x2000] = bytes([0x00, 0xE0])
    return bytes(rom)


def lynx() -> bytes:
    """Lynx, in the headerless form homebrew uses (BS93): every palette entry blue."""
    code = bytes([0xA2, 0x0F, 0xA9, 0xF0, 0x9D, 0xB0, 0xFD, 0x9E, 0xA0, 0xFD, 0xCA, 0x10, 0xF5, 0x80, 0xFE])
    size = len(code) + 10
    return bytes([0x80, 0x08, 0x02, 0x00, size >> 8, size & 255]) + b"BS93" + code


def vb() -> bytes:
    rom = bytearray(65536)
    rom[0xFFF0:0xFFF4] = bytes([0x00, 0xA8, 0x00, 0x00])  # JR to itself, where the console starts
    return bytes(rom)


def ngp() -> bytes:
    rom = bytearray(65536)
    rom[0:28] = b"COPYRIGHT BY SNK CORPORATION"  # the words the format's header starts with
    rom[0x1C:0x20] = (0x200040).to_bytes(4, "little")
    rom[0x23] = 0x10  # colour
    rom[0x24:0x30] = b"KESTREL TEST"
    rom[0x40:0x42] = bytes([0x68, 0xFE])  # JR to itself
    return bytes(rom)


def ws() -> bytes:
    rom = bytearray(65536)
    rom[0:2] = bytes([0xEB, 0xFE])  # JMP to itself
    rom[0xFFF0:0xFFF5] = bytes([0xEA, 0x00, 0x00, 0x00, 0xF0])  # JMP F000:0000
    checksum = sum(rom) & 0xFFFF
    rom[0xFFFE:0x10000] = checksum.to_bytes(2, "little")
    return bytes(rom)


def j64() -> bytes:
    rom = bytearray(0x20000)
    rom[0x400:0x408] = bytes([4, 4, 4, 4, 0x00, 0x80, 0x20, 0x00])  # bus width, entry $802000
    rom[0x2000:0x2002] = bytes([0x60, 0xFE])  # BRA to itself
    return bytes(rom)


def a78() -> bytes:
    """Atari 7800: 16 KB at $C000 under an A78 header; the background colour blue."""
    header = bytearray(128)
    header[0] = 1
    header[1:10] = b"ATARI7800"
    header[17:29] = b"KESTREL TEST"
    header[49:53] = (16384).to_bytes(4, "big")
    header[55] = header[56] = 1  # joysticks
    header[100:128] = b"ACTUAL CART DATA STARTS HERE"
    rom = bytearray(16384)
    code = bytes([0x78, 0xD8, 0xA9, 0x07, 0x85, 0x01, 0xA9, 0x84, 0x85, 0x20, 0x4C, 0x06, 0xC0])
    rom[0:len(code)] = code
    rom[0x3FFA:0x4000] = bytes([0x00, 0xC0] * 3)
    return bytes(header) + bytes(rom)


def a52() -> bytes:
    """Atari 5200: 16 KB at $8000; the background colour blue."""
    rom = bytearray(16384)
    code = bytes([0x78, 0xA9, 0x84, 0x8D, 0x1A, 0xC0, 0x8D, 0x10, 0x00, 0x4C, 0x01, 0x80])
    rom[0:len(code)] = code
    rom[0x3FFD] = 0x00
    rom[0x3FFE:0x4000] = bytes([0x00, 0x80])
    return bytes(rom)


def vec() -> bytes:
    """Vectrex: the cartridge header its own startup program reads, then a loop."""
    code = bytes([0x67, 0x20, 0x47, 0x43, 0x45, 0x20, 0x31, 0x39, 0x38, 0x32, 0x80, 0xFD, 0x0D, 0xF8, 0x50, 0x20, 0xAA])
    return padded(code + b"KESTREL\x80\x00" + bytes([0x20, 0xFE]), 4096)


def pokemini() -> bytes:
    rom = bytearray(0x10000)
    rom[0x2100:0x2102] = b"MN"
    for at in range(0x2102, 0x21A4, 6):
        rom[at:at + 2] = bytes([0xF1, 0xFF])
    rom[0x21B0:0x21BC] = b"KESTREL TEST"
    return bytes(rom)


def supervision() -> bytes:
    rom = bytearray(32768)
    rom[0x4000:0x4002] = bytes([0x80, 0xFE])  # BRA to itself at $C000
    rom[0x7FFA:0x8000] = bytes([0x00, 0xC0] * 3)
    return bytes(rom)


def gametank() -> bytes:
    rom = bytearray(32768)
    rom[0:2] = bytes([0x80, 0xFE])
    rom[0x7FFA:0x8000] = bytes([0x00, 0x80] * 3)
    return bytes(rom)


def tic() -> bytes:
    code = b"function TIC() cls(9) end\n"
    chunk = lambda kind, data: bytes([kind]) + len(data).to_bytes(2, "little") + b"\0" + data
    return chunk(17, b"") + chunk(5, code)  # the default palette, then the code


def wasm(function: bytes, body: bytes, pages: int) -> bytes:
    """A WebAssembly module with one exported function and the machine's own memory."""
    part = lambda kind, data: bytes([kind, len(data)]) + data
    return (b"\0asm\x01\0\0\0" + part(1, b"\x01\x60\x00\x00") + part(2, b"\x01\x03env\x06memory\x02\x00" + bytes([pages]))
            + part(3, b"\x01\x00") + part(7, b"\x01" + bytes([len(function)]) + function + b"\x00\x00")
            + part(10, b"\x01" + bytes([len(body) + 2]) + b"\x00" + body + b"\x0b"))


def wasm4() -> bytes:
    """Its first palette colour, at address 4, becomes blue (i32.store of $0000FF)."""
    return wasm(b"update", bytes([0x41, 0x04, 0x41, 0xFF, 0x01, 0x36, 0x02, 0x00]), 1)


def uze() -> bytes:
    program = bytes([0xFF, 0xCF])  # RJMP to itself
    header = bytearray(512)
    header[0:8] = b"UZEBOX\x01\x00"
    header[8:12] = len(program).to_bytes(4, "little")
    header[14:26] = b"KESTREL TEST"
    return bytes(header) + program


# Programs by file name. Those in a folder have an ending several consoles share: the folder says which it is.
MORE = {
    "selftest.sms": sms, "selftest.gg": gg, "selftest.sg": lambda: padded(z80_tms(), 8192), "selftest.pce": pce, "selftest.sgx": pce,
    "selftest.a26": a26, "selftest.lnx": lynx, "selftest.vb": vb, "selftest.ngp": ngp, "selftest.ws": ws, "selftest.j64": j64,
    "selftest.a78": a78, "selftest.a52": a52, "selftest.vec": vec, "selftest.min": pokemini, "selftest.sv": supervision,
    "selftest.duck": lambda: padded(bytes([0x18, 0xFE]), 32768), "selftest.nds": nds, "selftest.myv": lambda: padded(z80_tms(False), 8192),
    "selftest.vms": lambda: padded(bytes([0x01, 0xFE]), 1024),
    "selftest.p8": lambda: b"pico-8 cartridge // http://www.pico-8.com\nversion 41\n__lua__\nfunction _draw()\n cls(12)\nend\n",
    "selftest.tic": tic, "selftest.wasm": wasm4, "selftest.uw8": lambda: wasm(b"upd", b"", 4), "selftest.gtr": gametank,
    "selftest.nx": lambda: b"#1:MAIN PROGRAM\nCLS\nDO\nWAIT VBL\nLOOP\n", "selftest.hex": lambda: b":02000000FFCF30\n:00000001FF\n",
    "selftest.uze": uze, "selftest.ch8": lambda: bytes([0x12, 0x00]),
    "selftest.col": lambda: padded(bytes([0xAA, 0x55]), 8192), "selftest.int": lambda: bytes(8192), "selftest.chf": lambda: padded(b"\x55", 2048),
    "selftest.cart": lambda: bytes([0xFF]) * 8192, "selftest.crv": lambda: bytes(8192), "Odyssey 2/selftest.bin": lambda: bytes(2048),
    # Stand-ins for the consoles' own programs, written here: each starts, and at most turns the screen blue. They show
    # that a player's file would be found, kept and opened.
    "colecovision.rom": lambda: padded(z80_tms(), 8192), "o2rom.bin": lambda: padded(bytes([0x04, 0x00]), 1024),
    "exec.bin": lambda: padded(bytes([0x02, 0x20, 0x00, 0x01]), 8192), "grom.bin": lambda: bytes(2048),
    "sl31253.bin": lambda: padded(bytes([0x90, 0xFF]), 1024), "sl31254.bin": lambda: bytes(1024), "upd7801g.s01": lambda: bytes([0xFF]) * 4096,
    "bioscv.rom": lambda: padded(bytes([0x4C, 0x00, 0xF8]), 2042) + bytes([0x00, 0xF8] * 3),
}


if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    for name, make in (("nes", nes), ("sfc", snes), ("gb", gb), ("gba", gba), ("md", genesis)):
        with open(os.path.join(out, "selftest." + name), "wb") as f:
            f.write(make())
    for name, make in MORE.items():
        path = os.path.join(out, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(make())
