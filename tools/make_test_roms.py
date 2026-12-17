"""Writes tiny test programs of our own, one for each console, for the CI's self-test. Nothing in them comes from any
game. Usage: python tools/make_test_roms.py <folder>"""
import os
import sys


def nes() -> bytes:
    """A blue screen and a steady tone. Pressing A turns it red for good, so a save state can be told from now. For the
    self-test's features part, it also counts its frames at $0010-$0011; reads $0300 every frame, which it set to 0 and
    never writes again, copies it to $0302 and turns the screen green when it is $5A (a cheat's doing); and keeps "KSTL"
    and a count of its starts at $6000, in its battery-kept memory: an in-game save of its own."""
    # iNES header: 1 x 16 KB PRG, 1 x 8 KB CHR, mapper 0, battery-backed PRG RAM.
    header = b"NES\x1a" + bytes([1, 1, 0x02, 0x00]) + bytes(8)
    prg = bytearray(16384)
    vblank = bytes([0x2C, 0x02, 0x20, 0x10, 0xFB])  # BIT $2002, BPL back to it

    def store(value, address):
        return bytes([0xA9, value, 0x8D, address & 255, address >> 8])  # LDA #value, STA address

    def sta(address):
        return bytes([0x8D, address & 255, address >> 8])

    def backdrop(colour):
        return store(0x3F, 0x2006) + store(0, 0x2006) + store(colour, 0x2007) + store(0, 0x2006) + store(0, 0x2006)

    code = bytes([0x78, 0xD8]) + store(0, 0x2000) + store(0, 0x2001) + vblank + vblank
    code += bytes([0xA9, 0x00]) + sta(0x10) + sta(0x11) + sta(0x300) + sta(0x301) + sta(0x302)
    for i, c in enumerate(b"KSTL"):
        code += store(c, 0x6000 + i)
    code += bytes([0xEE, 0x04, 0x60])  # INC $6004: one more start
    code += backdrop(0x11) + store(0x08, 0x2001)
    # The first pulse channel: half duty, full volume, about 440 Hz.
    code += store(1, 0x4015) + store(0xBF, 0x4000) + store(0, 0x4001) + store(0xFD, 0x4002) + store(0, 0x4003)
    loop = 0xC000 + len(code)
    code += vblank
    code += bytes([0xE6, 0x10, 0xD0, 0x02, 0xE6, 0x11])  # INC $10, BNE over, INC $11
    read = store(1, 0x4016) + store(0, 0x4016) + bytes([0xAD, 0x16, 0x40, 0x29, 0x01])  # the first bit read is A
    code += read + bytes([0xF0, 0x05]) + store(1, 0x301)  # BEQ over: not pressed; else A was pressed, for good
    code += bytes([0xA2, 0x11])  # LDX #$11: blue
    code += bytes([0xAD, 0x00, 0x03]) + sta(0x302) + bytes([0xC9, 0x5A, 0xD0, 0x02, 0xA2, 0x1A])  # LDA $0300, STA $0302, CMP #$5A, BNE, LDX #$1A: green
    code += bytes([0xAD, 0x01, 0x03, 0xF0, 0x02, 0xA2, 0x16])  # LDA $0301, BEQ, LDX #$16: red
    code += store(0x3F, 0x2006) + store(0, 0x2006) + bytes([0x8E, 0x07, 0x20]) + store(0, 0x2006) + store(0, 0x2006)  # STX $2007
    code += bytes([0x4C, loop & 255, loop >> 8])
    assert len(code) < 0x3F00
    prg[0:len(code)] = code
    prg[0x3F00] = 0x40  # RTI
    prg[0x3FFA:0x4000] = bytes([0x00, 0xFF, 0x00, 0xC0, 0x00, 0xFF])  # NMI, RESET, IRQ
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


def gb_link() -> bytes:
    """Game Boy, for the link cable test: over and over, it waits for a byte clocked by the other end (answering $A1), keeps
    it at $C000 and shows it as the background's shade, then clocks that byte plus one itself and keeps the answer at $C001;
    $C002 counts the rounds. No interrupts: it watches SC's bit 7. Its header and GBX footer are gb()'s."""
    code, labels, jumps = bytearray(), {}, []

    def emit(*b): code.extend(b)
    def jr_nz(name): emit(0x20, 0); jumps.append((len(code) - 1, name))
    def jr(name): emit(0x18, 0); jumps.append((len(code) - 1, name))
    def label(name): labels[name] = len(code)

    emit(0xF3, 0x31, 0xFE, 0xDF)            # DI; LD SP,$DFFE
    emit(0xAF, 0xEA, 0x00, 0xC0, 0xEA, 0x01, 0xC0, 0xEA, 0x02, 0xC0)  # XOR A; LD ($C000),A; ($C001); ($C002)
    emit(0x3E, 0xE4, 0xE0, 0x47)            # BGP = $E4
    emit(0x3E, 0x91, 0xE0, 0x40)            # LCD and background on
    label("loop")
    emit(0x3E, 0xA1, 0xE0, 0x01)            # SB = $A1
    emit(0x3E, 0x80, 0xE0, 0x02)            # SC = $80: ready for the other end's clock
    label("slave")
    emit(0xF0, 0x02, 0xCB, 0x7F); jr_nz("slave")   # LDH A,(SC); BIT 7,A
    emit(0xF0, 0x01, 0xEA, 0x00, 0xC0, 0xE0, 0x47)  # A = SB; ($C000) = A; BGP = A
    emit(0x3C, 0xE0, 0x01)                  # SB = A + 1
    emit(0x3E, 0x81, 0xE0, 0x02)            # SC = $81: this end's clock
    label("master")
    emit(0xF0, 0x02, 0xCB, 0x7F); jr_nz("master")
    emit(0xF0, 0x01, 0xEA, 0x01, 0xC0)      # ($C001) = SB
    emit(0x21, 0x02, 0xC0, 0x34)            # INC ($C002)
    jr("loop")
    for at, name in jumps:
        code[at] = (labels[name] - (at + 1)) & 0xFF
    rom = bytearray(gb())
    rom[0x150:0x150 + 64] = bytes(64)
    rom[0x150:0x150 + len(code)] = code
    rom[0x134:0x134 + 15] = b"KESTREL LINK".ljust(15, b"\0")
    rom[0x14D] = (-sum(rom[0x134:0x14D]) - 25) & 0xFF
    return bytes(rom)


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
    """PC Engine: the background shown, every palette entry blue, then a loop. Mednafen shows the colour with the screen
    off as well; Geargrafx, as the console does, only once the VDC's background is on (ST0 #5, ST1 #$80, ST2 #0)."""
    code = bytes([0x78, 0xD4, 0xD8, 0xA9, 0xFF, 0x53, 0x01, 0x9C, 0x02, 0x04, 0x9C, 0x03, 0x04,  # SEI, CSH, CLD, I/O page in
                  0x03, 0x05, 0x13, 0x80, 0x23, 0x00, 0xA2, 0x00, 0xA0, 0x02,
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


def ps1_exe() -> bytes:
    """PlayStation PS-X EXE: sets up the GPU and fills the screen blue. Expected middle pixel: blue."""
    import struct
    words = []

    def gpu(port_offset: int, value: int) -> None:
        words.extend([0x3C090000 | (value >> 16), 0x35290000 | (value & 0xFFFF), 0xAD090000 | port_offset])

    words.append(0x3C081F80)  # lui t0, 0x1F80
    for value in (0x00000000, 0x03000000, 0x08000001, 0x06C60260, 0x07042018, 0x05000000):
        gpu(0x1814, value)  # GP1: reset, display on, 320x240 NTSC 15-bit, ranges, start
    for value in (0xE1000400, 0x02FF0000, 0x00000000, 0x00F00140):
        gpu(0x1810, value)  # GP0: draw to display area, fill blue (BGR 0xFF0000) at 0,0 size 320x240
    words += [0x1000FFFF, 0]  # b . ; nop
    code = b"".join(struct.pack("<I", w) for w in words)
    code += bytes(-len(code) % 0x800)
    header = bytearray(0x800)
    header[0:8] = b"PS-X EXE"
    struct.pack_into("<IIIIII", header, 0x10, 0x80010000, 0, 0x80010000, len(code), 0, 0)
    struct.pack_into("<II", header, 0x30, 0x801FFF00, 0)
    header[0x4C:0x4C + 55] = b"Sony Computer Entertainment Inc. for North America area"
    return bytes(header) + code


def n64() -> bytes:
    """Nintendo 64: the cartridge boot code (run from SP memory) fills a 320x240 16-bit framebuffer with blue and
    starts the video interface. Expected middle pixel: blue."""
    import struct
    t0, t1, t2, t3 = 8, 9, 10, 11

    def lui(rt, imm): return 0x3C000000 | rt << 16 | imm
    def ori(rt, rs, imm): return 0x34000000 | rs << 21 | rt << 16 | imm
    def sw(rt, off, base): return 0xAC000000 | base << 21 | rt << 16 | off
    def addiu(rt, rs, imm): return 0x24000000 | rs << 21 | rt << 16 | (imm & 0xFFFF)

    code = [lui(t0, 0xA010), lui(t1, 0x003F), ori(t1, t1, 0x003F), ori(t2, 0, 0x9600),
            sw(t1, 0, t0), addiu(t2, t2, -1), 0x14000000 | t2 << 21 | (-3 & 0xFFFF), addiu(t0, t0, 4),
            lui(t3, 0xA440)]
    vi = [(0x00, 0x00003202), (0x04, 0x00100000), (0x08, 320), (0x0C, 2), (0x14, 0x03E52239), (0x18, 0x20D),
          (0x1C, 0x00000C15), (0x20, 0x0C150C15), (0x24, 0x006C02EC), (0x28, 0x002501FF), (0x2C, 0x000E0204),
          (0x30, 0x200), (0x34, 0x400)]
    for register, value in vi:
        code += [lui(t1, value >> 16), ori(t1, t1, value & 0xFFFF), sw(t1, register, t3)]
    code += [0x1000FFFF, 0]  # b . ; nop
    rom = bytearray(0x100000)
    struct.pack_into(">IIII", rom, 0, 0x80371240, 0x0000000F, 0x80000400, 0x00001444)
    rom[0x20:0x34] = b"KESTREL SELF TEST".ljust(20)
    rom[0x3B:0x3F] = b"NKLE"
    for i, word in enumerate(code):
        struct.pack_into(">I", rom, 0x40 + i * 4, word)
    return bytes(rom)


def disc(system_id: str, files: dict, first: bytes = b"", base: int = 0, raw: bool = False, version: bytes = b";1") -> bytes:
    """A small data disc (ISO 9660): `first` opens it, then its directory and files. `base` is where on the disc the
    track starts. raw writes whole 2352-byte sectors, with the data 24 bytes in, as PlayStation discs are kept.
    A name with slashes is in folders."""
    both16 = lambda n: n.to_bytes(2, "little") + n.to_bytes(2, "big")
    both32 = lambda n: n.to_bytes(4, "little") + n.to_bytes(4, "big")

    def record(name: bytes, lba: int, size: int, folder: bool) -> bytes:
        body = bytes([0]) + both32(base + lba) + both32(size) + bytes(7) + bytes([2 if folder else 0, 0, 0]) + both16(1) + bytes([len(name)]) + name
        return bytes([len(body) + 1 + (len(body) + 1) % 2]) + body + bytes((len(body) + 1) % 2)

    sectors = {i: first[i * 2048:(i + 1) * 2048].ljust(2048, b"\0") for i in range((len(first) + 2047) // 2048)}
    folders = [""]
    for name in files:
        parts = name.split("/")[:-1]
        folders += [path for path in ("/".join(parts[:i + 1]) for i in range(len(parts))) if path not in folders]
    at_sector = {path: 20 + i for i, path in enumerate(folders)}
    up = lambda path: path.rpartition("/")[0]
    entries = {path: [record(b"\0", at_sector[path], 2048, True), record(b"\1", at_sector[up(path)], 2048, True)] for path in folders}
    for path in folders[1:]:
        entries[up(path)].append(record(path.rpartition("/")[2].encode(), at_sector[path], 2048, True))
    lba = 20 + len(folders)
    for name, data in files.items():
        entries[up(name)].append(record(name.rpartition("/")[2].encode() + version, lba, len(data), False))
        for at in range(0, max(len(data), 1), 2048):
            sectors[lba] = data[at:at + 2048].ljust(2048, b"\0")
            lba += 1
    volume = bytearray(2048)
    volume[0:7] = b"\x01CD001\x01"
    volume[8:40] = system_id.encode().ljust(32)
    volume[40:72] = b"KESTREL_TEST".ljust(32)
    volume[80:88] = both32(base + lba)
    volume[120:124] = volume[124:128] = both16(1)
    volume[128:132] = both16(2048)
    volume[156:190] = record(b"\0", 20, 2048, True)
    sectors[16] = bytes(volume)
    sectors[17] = b"\xffCD001\x01".ljust(2048, b"\0")
    for path in folders:
        sectors[at_sector[path]] = b"".join(entries[path]).ljust(2048, b"\0")
    out = bytearray()
    bcd = lambda n: n // 10 * 16 + n % 10
    for i in range(max(lba, 320)):  # a real disc is never shorter than a few seconds
        data = sectors.get(i, bytes(2048))
        if raw:
            at = base + i + 150
            out += bytes([0] + [0xFF] * 10 + [0, bcd(at // 4500), bcd(at // 75 % 60), bcd(at % 75), 2]) + bytes([0, 0, 8, 0] * 2) + data + bytes(280)
        else:
            out += data
    return bytes(out)


def cue(track: str, kind: str) -> bytes:
    return f'FILE "{track}" BINARY\n  TRACK 01 {kind}\n    INDEX 01 00:00:00\n'.encode()


def ps1_disc() -> bytes:
    return disc("PLAYSTATION", {"SYSTEM.CNF": b"BOOT = cdrom:\\KST.EXE;1\r\nTCB = 4\r\nEVENT = 10\r\nSTACK = 801FFF00\r\n", "KST.EXE": ps1_exe()}, raw=True)


def ps2_disc() -> bytes:
    """PlayStation 2 disc with a program that only loops: without Sony's BIOS nothing starts it, and ours (below) doesn't."""
    import struct
    program = struct.pack("<2I", 0x1000FFFF, 0)  # b . ; nop
    elf = b"\x7fELF" + bytes([1, 1, 1]) + bytes(9) + struct.pack("<2H5I6H", 2, 8, 1, 0x100000, 52, 0, 0x20924001, 52, 32, 1, 40, 0, 0)
    elf += struct.pack("<8I", 1, 0x80, 0x100000, 0x100000, len(program), len(program), 5, 0x80)
    return disc("PLAYSTATION", {"SYSTEM.CNF": b"BOOT2 = cdrom0:\\KEST_000.01;1\r\nVER = 1.00\r\nVMODE = NTSC\r\n", "KEST_000.01": elf.ljust(0x80, b"\0") + program})


def ps2_bios() -> bytes:
    """A stand-in for the PlayStation 2's BIOS, written here, with none of Sony's in it: a list of its parts as the emulator
    looks for them, and a first program that draws a blue 640x448 rectangle every frame. Expected middle pixel: blue."""
    import struct
    regs_at, draw_at = 0x200, 0x300
    lui = lambda r, v: 0x3C000000 | r << 16 | v
    ori = lambda r, s, v: 0x34000000 | s << 21 | r << 16 | v
    addiu = lambda r, s, v: 0x24000000 | s << 21 | r << 16 | v & 0xFFFF
    memory = lambda op, r, at, base: op << 26 | base << 21 | r << 16 | at
    lw, ld, sd, lq, sq = 0x23, 0x37, 0x3F, 0x1E, 0x1F
    bnez = lambda r, to: 0x14000000 | r << 21 | to & 0xFFFF
    beqz = lambda r, to: 0x10000000 | r << 21 | to & 0xFFFF
    registers = [(0x10, 0x740834504), (0x20, 1), (0x00, 0x66), (0x90, 0x1400),    # NTSC, interlaced, second circuit, 640 wide from 0
                 (0xA0, 636 | 50 << 12 | 3 << 23 | 2559 << 32 | 447 << 44), (0xE0, 0)]
    drawing = [(0x4C, 10 << 16), (0x4E, 140 | 1 << 32), (0x18, 0), (0x40, 639 << 16 | 447 << 48), (0x47, 0x30000), (0x1A, 1), (0x00, 6),
               (0x01, 0x3F80000080FF0000), (0x05, 0), (0x05, 640 << 4 | 448 << 20)]  # a sprite, blue, from corner to corner
    code = [0x40087800, 0, 0x3108FF00, bnez(8, 3), 0, 0x1000FFFF, 0,             # which processor is this? The small one waits for ever
            lui(16, 0xBFC0), ori(16, 16, regs_at), ori(9, 0, len(registers)),
            memory(lw, 10, 0, 16), memory(ld, 11, 8, 16), memory(sd, 11, 0, 10), addiu(9, 9, -1), bnez(9, -5), addiu(16, 16, 16),
            lui(12, 0xB000), ori(12, 12, 0x6000), lui(13, 0xB200), ori(13, 13, 0x1000), ori(14, 0, 8)]
    frame = len(code)
    code += [lui(16, 0xBFC0), ori(16, 16, draw_at), ori(9, 0, len(drawing) + 1),
             memory(lq, 11, 0, 16), memory(sq, 11, 0, 12), addiu(9, 9, -1), bnez(9, -4), addiu(16, 16, 16),
             memory(sd, 14, 0, 13), memory(ld, 15, 0, 13), 0x31EF0008, beqz(15, -3), 0]  # until the next picture starts
    code += [0x10000000 | frame - len(code) - 1 & 0xFFFF, 0]
    first = bytearray(0x1000)
    struct.pack_into(f"<{len(code)}I", first, 0, *code)
    assert len(code) * 4 <= regs_at
    for i, (register, value) in enumerate(registers):
        struct.pack_into("<2IQ", first, regs_at + 16 * i, 0xB2000000 + register, 0, value)
    struct.pack_into("<2Q", first, draw_at, len(drawing) | 1 << 15 | 1 << 60, 0xE)
    for i, (register, value) in enumerate(drawing):
        struct.pack_into("<2Q", first, draw_at + 16 + 16 * i, value, register)
    entry = lambda name, size: struct.pack("<10sHI", name, 0, size)
    parts = entry(b"RESET", len(first)) + entry(b"ROMDIR", 0x50) + entry(b"EXTINFO", 0x20) + entry(b"ROMVER", 16) + bytes(16)
    return (bytes(first) + parts + bytes(16) + b"20260101-000000\0" + b"0200AC20260101\n\0").ljust(4 << 20, b"\0")


def gamecube(wii: bool = False) -> bytes:
    """GameCube or Wii program: sets the picture up as 480 lines and fills it, in memory, with blue. Expected middle pixel: blue."""
    import struct
    base, picture = 0x80004000 if wii else 0x80003100, 0x00200000  # a Wii keeps notes of its own at 0x3100
    code = []
    def put(register, value):
        code.extend([0x3C000000 | register << 21 | value >> 16, 0x60000000 | register << 21 | register << 16 | value & 0xFFFF])  # LIS; ORI
    put(3, 0xCC002000)  # the video interface
    for at, value in ((0x04, 0x476901AD), (0x08, 0x02EA5140), (0x0C, 0x00030018), (0x10, 0x00020019), (0x14, 0x410C410C), (0x18, 0x40ED40ED),
                      (0x1C, picture), (0x24, picture + 1280), (0x48, 0x28500100), (0x00, 0x0F060001)):
        put(4, value)
        code.append(0x90830000 | at)             # STW r4,at(r3)
    put(5, 0x80000000 + picture - 4)
    put(6, 640 * 480 * 2 // 4)
    put(4, 0x1DFF1D6B)                           # two blue pixels: Y, U, Y, V
    code += [0x7CC903A6, 0x94850004, 0x4200FFFC, 0x48000000]  # MTCTR r6; STWU r4,4(r5); BDNZ; then for ever
    if wii:
        code.append(0x7C13FBA6)  # MTSPR HID4: only a Wii has it, which is how a program for one is known. Never reached.
    body = struct.pack(f">{len(code)}I", *code).ljust(0x200, b"\0")
    head = bytearray(0x100)
    struct.pack_into(">I", head, 0x00, 0x100)      # where the code is in the file, in memory, and how long
    struct.pack_into(">I", head, 0x48, base)
    struct.pack_into(">I", head, 0x90, len(body))
    struct.pack_into(">I", head, 0xE0, base)
    return bytes(head) + body


def n3ds() -> bytes:
    """3DS program (3DSX): asks the system's graphics service to fill both screens with blue. Expected middle pixel: blue."""
    import struct
    base = 0x00100000
    calls, name, fill, end = 33 * 4, 58 * 4, 60 * 4, 61 * 4
    def near(register, at, to):  # ADR: from two instructions on
        assert 0 <= to - at * 4 - 8 < 256
        return 0xE28F0000 | register << 12 | to - at * 4 - 8
    code = [0xEE1D4F70, 0xE2844080, near(1, 2, name), 0xEF00002D, 0xE1A05001, near(6, 5, calls)]  # r4: where requests go; r5 = "srv:"
    for i in range(5):
        code += [0xE8B6008F, 0xE884008F, 0xE1A00005, 0xEF000032]  # LDMIA r6!,{r0-r3,r7}; STMIA r4,{...}; MOV r0,r5; send it
        if i == 1:
            code.append(0xE594500C)                               # LDR r5,[r4,#12]: the graphics service, from here on
    loop = len(code)
    code += [0xE3A00401, 0xE3A01000, 0xEF00000A, 0xEA000000 | loop - (loop + 3) - 2 & 0xFFFFFF]  # sleep a frame, for ever
    body = struct.pack(f"<{len(code)}I", *code).ljust(calls, b"\0")
    assert len(body) == calls
    body += struct.pack("<5I", 0x00010002, 0x20, 0, 0, 0)                                       # RegisterClient
    body += struct.pack("<I8s2I", 0x00050100, b"gsp::Gpu", 8, 0)                                # GetServiceHandle
    body += struct.pack("<5I", 0x00160042, 0, 0, 0xFFFF8001, 0)                                 # AcquireRight, for this program
    for register in (0x202204, 0x202A04):                                                       # WriteHWRegs: each screen's fill
        body += struct.pack("<5I", 0x00010082, register, 4, 4 << 14 | 2, base + fill)
    body += b"srv:\0\0\0\0" + struct.pack("<I", 0x01FF0000)                                    # on, and blue
    assert len(body) == end
    body = body.ljust(0x1000, b"\0")
    return struct.pack("<4sHHII4I", b"3DSX", 32, 8, 0, 0, len(body), 0, 0, 0) + bytes(24) + body


def psp_program() -> bytes:
    """PSP ELF: fills a 512x272 picture in video memory with blue and shows it, through three of the system's display
    calls. Expected middle pixel: blue."""
    import struct
    base, start = 0x08804000, 0x100  # where it is loaded, and where that begins in the file
    info, code_at, stubs, names, numbers, calls = 0x000, 0x040, 0x100, 0x120, 0x130, 0x140  # from the base
    lui = lambda r, v: 0x3C000000 | r << 16 | v
    ori = lambda r, s, v: 0x34000000 | s << 21 | r << 16 | v
    addiu = lambda r, s, v: 0x24000000 | s << 21 | r << 16 | v & 0xFFFF
    call = lambda i: 0x0C000000 | (base + calls + 8 * i) >> 2 & 0x3FFFFFF
    a0, a1, a2, a3, t0, t1, t2 = 4, 5, 6, 7, 8, 9, 10
    code = [addiu(a0, 0, 0), addiu(a1, 0, 480), call(0), addiu(a2, 0, 272),                 # sceDisplaySetMode(0, 480, 272)
            lui(t0, 0x4400), lui(t1, 2), ori(t1, t1, 0x2000), lui(t2, 0xFFFF),              # 512 * 272 pixels
            0xAD0A0000, addiu(t1, t1, -1), 0x15200000 | -3 & 0xFFFF, addiu(t0, t0, 4),      # SW t2,(t0); ...; BNEZ t1
            lui(a0, 0x4400), addiu(a1, 0, 512), addiu(a2, 0, 3), call(1), addiu(a3, 0, 0),  # sceDisplaySetFrameBuf
            call(2), 0, 0x1000FFFD, 0]                                                      # sceDisplayWaitVblankStart, for ever
    body = bytearray(0x160)
    struct.pack_into("<HH28sIIIII", body, info, 0, 0x0101, b"KESTREL", base + 0x8000, base + stubs, base + stubs, base + stubs, base + stubs + 20)
    struct.pack_into(f"<{len(code)}I", body, code_at, *code)
    struct.pack_into("<IHHBBHII", body, stubs, base + names, 0, 0x4001, 5, 0, 3, base + numbers, base + calls)
    body[names:names + 11] = b"sceDisplay\0"
    struct.pack_into("<3I", body, numbers, 0x0E20F177, 0x289D82FE, 0x984C27E7)
    for i in range(3):
        struct.pack_into("<2I", body, calls + 8 * i, 0x03E00008, 0)  # JR RA; the system fills these in
    head = b"\x7fELF\x01\x01\x01".ljust(16, b"\0") + struct.pack("<HHIIIIIHHHHHH", 2, 8, 1, base + code_at, 52, 0, 0x10A23001, 52, 32, 1, 40, 0, 0)
    head += struct.pack("<8I", 1, start, base, start + info, len(body), len(body), 7, 16)
    return head.ljust(start, b"\0") + bytes(body)


def psp_disc() -> bytes:
    import struct
    facts = [("CATEGORY", "UG"), ("DISC_ID", "KSTR00001"), ("DISC_VERSION", "1.00"), ("PSP_SYSTEM_VER", "1.00"), ("TITLE", "Kestrel test")]
    index, keys, data = b"", b"", b""
    for key, value in facts:
        size = len(value) + 1
        index += struct.pack("<HHIII", len(keys), 0x0204, size, (size + 3) // 4 * 4, len(data))
        keys += key.encode() + b"\0"
        data += value.encode().ljust((size + 3) // 4 * 4, b"\0")
    keys = keys.ljust((len(keys) + 3) // 4 * 4, b"\0")
    sfo = struct.pack("<4sIIII", b"\0PSF", 0x101, 20 + len(index), 20 + len(index) + len(keys), len(facts)) + index + keys + data
    return disc("PSP GAME", {"PSP_GAME/PARAM.SFO": sfo, "PSP_GAME/SYSDIR/EBOOT.BIN": psp_program()}, version=b"")


def saturn_disc() -> bytes:
    head = bytearray(0x1000)
    head[0:16] = b"SEGA SEGASATURN "
    head[0x10:0x20] = b"SEGA ENTERPRISES"
    head[0x20:0x40] = b"T-00000   V1.000".ljust(32)
    head[0x40:0x50] = b"U".ljust(16)
    head[0x60:0xD0] = b"KESTREL TEST".ljust(112)
    return disc("SEGA SEGASATURN", {"0.BIN": bytes(2048)}, bytes(head))


def superh(writes: list, order: str, tail: list) -> bytes:
    """Saturn and Dreamcast code: stores each (address, value, bytes) and goes on with `tail`, which finds the last
    address in r1 and the last value in r0."""
    code, pool = [], []
    for address, value, size in writes:
        for register, word in ((1, address), (0, value)):
            code.append((register, len(pool)))
            pool.append(word)
        code.append({1: 0x2100, 2: 0x2101, 4: 0x2102}[size])  # MOV.B/W/L R0,@R1
    code += tail
    start = (len(code) + 1) // 2 * 2  # in halfwords, on a whole word
    out = bytearray()
    for at, one in enumerate(code):
        if isinstance(one, tuple):  # MOV.L @(d,PC),Rn counts from the next whole word
            one = 0xD000 | one[0] << 8 | ((start + one[1] * 2) * 2 - (at * 2 & ~3) - 4) // 4
        out += one.to_bytes(2, order)
    return bytes(out.ljust(start * 2, b"\0")) + b"".join(word.to_bytes(4, order) for word in pool)


def saturn_bios() -> bytes:
    """Stands in for the console's startup program: SH-2 code that makes the back screen blue. Expected middle pixel: blue."""
    rom = bytearray(0x80000)
    for at, value in ((0, 0x200), (4, 0x06002000), (8, 0x200), (12, 0x06002000)):
        rom[at:at + 4] = value.to_bytes(4, "big")
    vdp2 = 0x25F80000
    code = superh([(vdp2 + 0x20, 0, 2), (vdp2 + 0xAC, 0, 2), (vdp2 + 0xAE, 0, 2), (0x25E00000, 0x7C00, 2), (vdp2, 0x8000, 2)], "big",
                  [0xAFFE, 0x0009])  # BRA to itself; NOP
    rom[0x200:0x200 + len(code)] = code
    return bytes(rom)


def dreamcast_disc() -> bytes:
    """The high-density track: its header names a program, and the header's own startup code fills the picture with
    blue, then keeps writing to it. Expected middle pixel: blue."""
    head = bytearray(0x8000)
    for at, words in ((0, b"SEGA SEGAKATANA "), (0x10, b"SEGA ENTERPRISES"), (0x20, b"0000 GD-ROM1/1  "), (0x30, b"JUE     "), (0x38, b"E000F10"),
                      (0x40, b"T00000    V1.000"), (0x50, b"20260101        "), (0x60, b"1ST_READ.BIN    "), (0x70, b"KESTREL         "),
                      (0x80, b"KESTREL TEST".ljust(128))):
        head[at:at + len(words)] = words
    loop = bytes([0xFE, 0xAF, 0x09, 0x00])
    video = 0xA05F8000
    # 640x480 in 16-bit colour from the start of video memory, its 153,600 pairs of pixels 75 * 2048 of them counted in r2.
    code = superh([(video + 0xE8, 0x00160000, 4), (video + 0x50, 0, 4), (video + 0x54, 0, 4), (video + 0x5C, 319 | 479 << 10 | 1 << 20, 4),
                   (video + 0x44, 0x00800005, 4), (0xA5000000, 0x001F001F, 4)], "little",
                  [0xE24B, 0x4218, 0x4208, 0x4200,          # MOV #75,R2; SHLL8; SHLL2; SHLL
                   0x2102, 0x7104, 0x4210, 0x8BFB,          # MOV.L R0,@R1; ADD #4,R1; DT R2; BF back
                   0x71FC, 0x2102, 0xAFFD, 0x0009])         # ADD #-4,R1; MOV.L R0,@R1; BRA to the store; NOP
    head[0x300:0x300 + len(code)] = code
    return disc("SEGA SEGAKATANA", {"1ST_READ.BIN": loop.ljust(2048, b"\0")}, bytes(head), base=45000)


def arcade_invaders() -> bytes:
    """Arcade: a ROM set of our own for MAME's Space Invaders board (mw8080bw.cpp), with MAME's names for its four 2 KB
    program ROMs, so MAME runs it (their checksums are ours, not the game's: MAME only warns, and the libretro build shows
    no warnings). An 8080 program that turns every pixel of the screen on, then keeps the watchdog fed."""
    import io, zipfile
    code = bytes([0xF3, 0x31, 0x00, 0x24,            # DI; LXI SP,2400h
                  0x21, 0x00, 0x24,                  # LXI H,2400h (the screen)
                  0x36, 0xFF, 0x23, 0x7C, 0xFE, 0x40, 0xC2, 0x07, 0x00,  # MVI M,FFh; INX H; MOV A,H; CPI 40h; JNZ
                  0xD3, 0x06, 0xC3, 0x10, 0x00])     # OUT 6 (the watchdog); JMP back
    program = code.ljust(0x2000, b"\0")
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for i, name in enumerate(["9316b-0869_m739h.h1", "9316b-0856_m739g.g1", "9316b-0855_m739f.f1", "9316b-0854_m739e.e1"]):
            z.writestr(name, program[i * 0x800:(i + 1) * 0x800])
    return out.getvalue()


def nro() -> bytes:
    """Nintendo Switch: only an NRO's header, written here (the "NRO0" magic 16 bytes in, its size and three empty
    segments), so the library has a Switch game and a Switch 2 game to find. Not a program: their emulators run on 64-bit ARM
    only, never on the CI's emulator, and need the player's own keys and firmware besides."""
    import struct
    size = 0x1000
    head = bytearray(size)
    struct.pack_into("<I", head, 0x04, 0x80)                     # where the module header would be
    head[0x10:0x14] = b"NRO0"
    struct.pack_into("<III", head, 0x14, 0, size, 0)             # version, size, flags
    struct.pack_into("<6I", head, 0x20, 0x80, 0, 0x80, 0, 0x80, 0)  # text, ro and data: where, how long
    return bytes(head)


# The home computers and the PC-FX (SelfTest's "computers" part). Where a computer has its ROMs built into its emulator, a
# program that turns the screen blue; where the player's own ROMs are needed, an empty disk, cartridge or program of the
# right shape, which shows that the game is found and that the app says which file it needs.

def pcfx_track() -> bytes:
    """The start of a PC-FX disc's data track, which names it; enough to be known as one. It needs the player's BIOS."""
    return padded(b"PC-FX:Hu_CD-ROM " + bytes(0x7F0), 2048 * 64)


def amiga() -> bytes:
    """A floppy (.adf) whose boot block turns the screen blue: no interrupts, no DMA, COLOR00 blue, again and again."""
    boot = bytearray(1024)
    boot[0:4] = b"DOS\0"
    boot[8:12] = (880).to_bytes(4, "big")
    code = bytes.fromhex("33FC7FFF00DFF09A" "33FC7FFF00DFF096" "33FC000F00DFF180" "60F6")
    boot[12:12 + len(code)] = code
    total = 0
    for at in range(0, 1024, 4):
        total += int.from_bytes(boot[at:at + 4], "big")
        if total > 0xFFFFFFFF:
            total = (total & 0xFFFFFFFF) + 1
    boot[4:8] = (~total & 0xFFFFFFFF).to_bytes(4, "big")
    return bytes(boot) + bytes(901120 - 1024)


def dos() -> bytes:
    """A zip with one program (BLUE.COM): VGA's 320x200 mode, every pixel colour 1, blue, then a loop."""
    import io, zipfile
    program = bytes.fromhex("B81300" "CD10" "B800A0" "8EC0" "31FF" "B900FA" "B001" "F3AA" "EBFE")
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as z:
        z.writestr("BLUE.COM", program)
    return out.getvalue()


def atari8bit() -> bytes:
    """A program file (.xex) at 0x2000: the background blue, the playfield off, then a loop."""
    code = bytes([0xA9, 0x8A, 0x8D, 0xC8, 0x02,   # LDA #$8A, STA COLOR4
                  0xA9, 0x00, 0x8D, 0x2F, 0x02,   # LDA #0, STA SDMCTL
                  0x4C, 0x0A, 0x20])              # JMP $200A
    return (b"\xFF\xFF" + (0x2000).to_bytes(2, "little") + (0x2000 + len(code) - 1).to_bytes(2, "little") + code +
            bytes([0xE0, 0x02, 0xE1, 0x02, 0x00, 0x20]))  # RUNAD: 0x2000


def zx81() -> bytes:
    """A program file (.p): the system variables from 0x4009 as a ZX81 saves them, an empty program and display."""
    d_file = 0x407D
    vars_ = d_file + 25
    e_line = vars_ + 1
    sysvars = bytearray(d_file - 0x4009)
    def word(at, value): sysvars[at - 0x4009:at - 0x4009 + 2] = value.to_bytes(2, "little")
    word(0x400A, 2)                         # E_PPC
    word(0x400C, d_file); word(0x400E, d_file + 1); word(0x4010, vars_)
    word(0x4014, e_line); word(0x4016, e_line + 4); word(0x4018, e_line + 5); word(0x401A, e_line + 5)
    sysvars[0x4028 - 0x4009] = 0x1E         # MARGIN
    word(0x4029, d_file)                    # NXTLIN
    sysvars[0x403B - 0x4009] = 0x40         # CDFLAG: slow mode
    display = bytes([0x76] * 25)            # a collapsed display: 25 line ends
    return bytes(sysvars) + display + bytes([0x80])


def zx_spectrum() -> bytes:
    """A 48K snapshot (.z80, version 1, not packed): a blue border, every attribute blue paper, the program a loop."""
    head = bytearray(30)
    head[6:8] = (0x8000).to_bytes(2, "little")      # PC: the loop below
    head[8:10] = (0xFF00).to_bytes(2, "little")     # SP
    head[12] = 1 << 1                               # the border blue; not packed
    head[29] = 1                                    # interrupt mode 1
    ram = bytearray(0xC000)                         # 0x4000 to 0xFFFF
    ram[0x1800:0x1B00] = bytes([0x08]) * 0x300      # attributes: blue paper
    ram[0x4000:0x4002] = bytes([0x18, 0xFE])        # 0x8000: JR $
    return bytes(head + ram)


def d98() -> bytes:
    """An empty, unformatted PC-98 floppy in the D88 form: its header and nothing more. The machine starts, and waits."""
    head = bytearray(0x2B0)
    head[0:8] = b"SELFTEST"
    head[0x1B] = 0x20                       # 2HD
    head[0x1C:0x20] = (0x2B0).to_bytes(4, "little")
    return bytes(head)


def amstrad_cpc() -> bytes:
    """A 64K snapshot (.sna, version 1): every ink and the border the hardware's blue, the program a loop at 0x4000."""
    head = bytearray(0x100)
    head[0:8] = b"MV - SNA"
    head[0x10] = 1
    head[0x21:0x23] = (0xC000).to_bytes(2, "little")  # SP
    head[0x23:0x25] = (0x4000).to_bytes(2, "little")  # PC
    head[0x25] = 1                                     # interrupt mode 1
    head[0x2F:0x40] = bytes([0x15]) * 17               # sixteen inks and the border: bright blue
    head[0x40] = 0x8D                                  # mode 1, both ROMs off
    head[0x43:0x55] = bytes([63, 40, 46, 0x8E, 38, 0, 25, 30, 0, 7, 0, 0, 0x30, 0, 0xC0, 0, 0, 0])  # the CRTC as the firmware sets it
    head[0x6B:0x6D] = (64).to_bytes(2, "little")
    ram = bytearray(0x10000)
    ram[0x4000:0x4002] = bytes([0x18, 0xFE])           # JR $
    return bytes(head + ram)


def crt(kind: bytes) -> bytes:
    """An empty cartridge file of VICE's kind, its header naming the machine."""
    head = bytearray(0x40)
    head[0:len(kind)] = kind
    head[0x10:0x14] = (0x40).to_bytes(4, "big")
    head[0x14:0x16] = bytes([1, 0])
    return bytes(head) + b"CHIP" + (0x2010).to_bytes(4, "big") + bytes(4) + (0x8000).to_bytes(2, "big") + (0x2000).to_bytes(2, "big") + bytes(0x2000)


# The computers' test files, by name.
COMPUTERS = {
    "PC-FX/selftest.cue": lambda: cue("fx.bin", "MODE1/2048"),
    "PC-FX/fx.bin": pcfx_track,
    "selftest.d64": lambda: bytes(174848),
    "selftest.adf": amiga,
    "DOS/selftest.zip": dos,
    "selftest-pet.prg": lambda: bytes([0x01, 0x04, 0, 0]),
    "selftest.do": lambda: bytes(143360),
    "selftest.xex": atari8bit,
    "selftest-vic.prg": lambda: bytes([0x01, 0x10, 0, 0]),
    "selftest.p": zx81,
    "selftest.z80": zx_spectrum,
    "selftest.2d": lambda: bytes(348160),
    "selftest.d98": d98,
    "selftest-cpc.sna": amstrad_cpc,
    "selftest.tap": lambda: b"C16-TAPE-RAW" + bytes(20),
    "selftest.hvf": lambda: bytes(819200),
    "selftest-128.crt": lambda: crt(b"C128 CARTRIDGE  "),
    "selftest.st": lambda: bytes(737280),
}


# Programs by file name. Those in a folder have an ending several consoles share: the folder says which it is.
MORE = {
    # An arcade game is a zip named as MAME names the set: found by that name, as the player's would be.
    "Arcade/invaders.zip": arcade_invaders,
    "selftest.sms": sms, "selftest.gg": gg, "selftest.sg": lambda: padded(z80_tms(), 8192), "selftest.pce": pce, "selftest.sgx": pce,
    "selftest.a26": a26, "selftest.lnx": lynx, "selftest.vb": vb, "selftest.ngp": ngp, "selftest.ws": ws, "selftest.j64": j64,
    "selftest.a78": a78, "selftest.a52": a52, "selftest.vec": vec, "selftest.min": pokemini, "selftest.sv": supervision,
    "selftest.duck": lambda: padded(bytes([0x18, 0xFE]), 32768), "selftest.nds": nds, "selftest.myv": lambda: padded(z80_tms(False), 8192),
    "selftest.vms": lambda: padded(bytes([0x01, 0xFE]), 1024),
    "selftest.p8": lambda: b"pico-8 cartridge // http://www.pico-8.com\nversion 41\n__lua__\nfunction _draw()\n cls(12)\nend\n",
    "selftest.tic": tic, "selftest.wasm": wasm4, "selftest.uw8": lambda: wasm(b"upd", b"", 4), "selftest.gtr": gametank,
    "selftest.nx": lambda: b"#1:MAIN PROGRAM\nCLS\nDO\nWAIT VBL\nLOOP\n", "selftest.hex": lambda: b":02000000FFCF30\n:00000001FF\n",
    "selftest.z64": n64, "PS1/selftest.cue": lambda: cue("game.bin", "MODE2/2352"), "PS1/game.bin": ps1_disc,
    # A game of two discs, for Switch disc: a .m3u of two sheets, each with its own copy of the PlayStation program.
    "Two Discs/Kestrel Two Discs.m3u": lambda: b"Kestrel Two Discs (Disc 1).cue\nKestrel Two Discs (Disc 2).cue\n",
    "Two Discs/Kestrel Two Discs (Disc 1).cue": lambda: cue("disc1.bin", "MODE2/2352"), "Two Discs/disc1.bin": ps1_disc,
    "Two Discs/Kestrel Two Discs (Disc 2).cue": lambda: cue("disc2.bin", "MODE2/2352"), "Two Discs/disc2.bin": ps1_disc, "PSP/selftest.iso": psp_disc, "selftest.dol": gamecube, "Wii/selftest.dol": lambda: gamecube(True), "selftest.3dsx": n3ds,
    "Sega CD/selftest.iso": lambda: stir_mcd(), "MSX/selftest.rom": lambda: stir_msx(),
    # Only found, not played: the CI's emulator can't run these two consoles' emulators (an empty package, an empty archive).
    "selftest.vpk": lambda: b"PK\x05\x06" + bytes(18), "selftest.wua": lambda: bytes(4096),
    # An empty archive, only to be found: touchHLE needs a real game, and there is none of our own.
    "selftest.ipa": lambda: b"PK\x05\x06" + bytes(18),
    # Only found: a Switch game, and one in a folder named for the Switch 2, which ends the same way.
    "selftest.nro": nro, "Switch 2/selftest.nro": nro,
    "selftest.xiso": lambda: bytes(0x10000) + b"MICROSOFT*XBOX*MEDIA" + bytes(0x7EC) + b"MICROSOFT*XBOX*MEDIA", "PS2/selftest.iso": ps2_disc, "PS2/our-own-ps2.bin": ps2_bios,
    "Discs/selftest.cue": lambda: cue("track01.bin", "MODE1/2048"), "Discs/track01.bin": saturn_disc, "mpr-17933.bin": saturn_bios,
    "GD/selftest.gdi": lambda: b"3\n1 0 4 2048 track01.bin 0\n2 450 0 2352 track02.raw 0\n3 45000 4 2048 track03.bin 0\n",
    "GD/track01.bin": lambda: bytes(2048 * 300), "GD/track02.raw": lambda: bytes(2352 * 300), "GD/track03.bin": dreamcast_disc,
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


# For the test in docs/online-cores.md: programs that read both controllers every frame and stir them into the console's
# memory, so that two devices that run them differently soon have different memory. With the same buttons, any device
# should end each 120 frames with the same memory.

def stir_a26() -> bytes:
    """Atari 2600: each frame, both joysticks and the fire button mixed into 112 bytes of memory; the last one is the
    background's colour."""
    def rel(at, to): return (to - (at + 2)) & 0xFF
    # The console starts with random memory and flags: SEI CLD CLC; stack; Y = 0; clear 0-255.
    code = [0x78, 0xD8, 0x18, 0xA2, 0xFF, 0x9A, 0xA0, 0x00, 0xA9, 0x00, 0xAA, 0x95, 0x00, 0xE8, 0xD0, 0xFB]
    frame = len(code)
    code += [0xA9, 0x02, 0x85, 0x00, 0x85, 0x02, 0x85, 0x02, 0x85, 0x02, 0xA9, 0x00, 0x85, 0x00]  # 3 lines of VSYNC
    # The fire button's register has seven bits nothing drives, which Stella can make random: only bit 7 is kept.
    code += [0x18, 0xA5, 0x0C, 0x29, 0x80, 0x4D, 0x80, 0x02, 0x45, 0x80, 0x0A, 0x65, 0x81, 0x85, 0x80, 0x69, 0x3B, 0x85, 0x81, 0xA2, 0x00]
    loop = len(code)  # LDA $82,X; ADC $80; ROL; EOR $81; STA $82,X; STA $80; INX; CPX #$70; BNE
    code += [0xB5, 0x82, 0x65, 0x80, 0x2A, 0x45, 0x81, 0x95, 0x82, 0x85, 0x80, 0xE8, 0xE0, 0x70, 0xD0]
    code += [rel(len(code) - 1, loop)]
    code += [0x85, 0x09, 0xA0, 0xE6]  # STA COLUBK; LDY #230
    lines = len(code)
    code += [0x85, 0x02, 0x88, 0xD0]  # STA WSYNC; DEY; BNE
    code += [rel(len(code) - 1, lines), 0x4C, frame & 0xFF, 0xF8 | frame >> 8]
    rom = bytearray(2048)
    rom[:len(code)] = bytes(code)
    rom[0x7FC:0x800] = bytes([0x00, 0xF8, 0x00, 0xF8])
    return bytes(rom)


def coleco_bios() -> bytes:
    """A stand-in for the ColecoVision's BIOS, written here: it starts the cartridge at the address in its header."""
    return padded(bytes([0x2A, 0x0A, 0x80, 0xE9]), 8192)  # LD HL,($800A); JP (HL)


def stir_coleco() -> bytes:
    """ColecoVision: each picture, both controllers mixed into 256 bytes of memory; the last one is the border's colour."""
    start = 0x800C
    init = z80_tms()[1:-2]  # the picture chip's registers, without DI and the endless loop
    # DI; LD SP,$7400; all 1 KB of memory cleared, as the console starts with it random (LDIR from $6000).
    code = bytes([0xF3, 0x31, 0x00, 0x74, 0x21, 0x00, 0x60, 0x11, 0x01, 0x60, 0x01, 0xFF, 0x03, 0x36, 0x00, 0xED, 0xB0]) + init + bytes([0x3E, 0x00])  # DI; LD SP,$7400; ...; A = 0
    frame = start + len(code)
    code += bytes([0xDB, 0xBF, 0x07, 0x30, 0xFB])  # until the picture chip's frame flag: IN A,($BF); RLCA; JR NC
    # Both controllers' joysticks (OUT ($C0)), then both keypads (OUT ($80)), each pair XORed, then XOR (HL), RLCA, to C.
    code += bytes([0xD3, 0xC0, 0xDB, 0xFC, 0x47, 0xDB, 0xFF, 0xA8, 0x47, 0xD3, 0x80, 0xDB, 0xFC, 0xA8, 0x47, 0xDB, 0xFF, 0x07, 0xA8,
                   0x21, 0x00, 0x60, 0xAE, 0x07, 0x4F])
    code += bytes([0x7E, 0x89, 0x17, 0xA9, 0x77, 0x4F, 0x23, 0x7D, 0xB7, 0x20, 0xF5])  # 256 times: stir (HL) with C
    code += bytes([0x79, 0xE6, 0x0F, 0xD3, 0xBF, 0x3E, 0x87, 0xD3, 0xBF, 0xC3, frame & 0xFF, frame >> 8])
    return padded(bytes([0xAA, 0x55]) + bytes(8) + start.to_bytes(2, "little") + code, 8192)


def kinp(frames: int = 3600, players: int = 2, seed: int = 2026) -> bytes:
    """A recording (docs/online-cores.md): buttons held for a few frames at a time, from a fixed seed."""
    import random, struct
    pick = random.Random(seed)
    held = [0] * players
    out = bytearray(b"KINP" + bytes([1, players]) + struct.pack("<i", frames))
    for _ in range(frames):
        for p in range(players):
            if pick.random() < 0.15:
                held[p] = pick.getrandbits(12)  # B, Y, Select, Start, the pad's four ways, A, X, L, R
                if pick.random() < 0.3:
                    held[p] |= 1 << (16 + pick.randrange(12))  # a keypad key: 1-9, *, 0, #
            out += struct.pack("<i4h", held[p], 0, 0, 0, 0)
    return bytes(out)


def stir_a52() -> bytes:
    """Atari 5200, for the online test: the keypad (KBCODE, SKSTAT), both triggers and the four pots read every frame and
    stirred into 256 bytes at $0300. Started by the core's own built-in startup program: no player's file is needed."""
    code = bytes([
        0x78, 0xD8, 0xA9, 0x00, 0x8D, 0x0E, 0xD4, 0x8D, 0x00, 0xD4,  # SEI CLD; no interrupts from the picture chip, nor its DMA
        0xAA, 0x95, 0x00, 0x9D, 0x00, 0x02, 0x9D, 0x00, 0x03, 0xE8, 0xD0, 0xF5,  # $00-$FF, $0200-$03FF cleared
        0xA9, 0x03, 0x8D, 0x0F, 0xE8, 0x8D, 0x0B, 0xE8,  # SKCTL: keypad scanning and pots on; POTGO
        0xAD, 0x0B, 0xD4, 0xC9, 0x64, 0x90, 0xF9, 0xAD, 0x0B, 0xD4, 0xC9, 0x64, 0xB0, 0xF9,  # once a frame: VCOUNT past 100, and back
        0xAD, 0x09, 0xE8, 0x4D, 0x0F, 0xE8, 0x4D, 0x10, 0xC0, 0x0A, 0x4D, 0x11, 0xC0,  # KBCODE ^ SKSTAT ^ TRIG0, ASL, ^ TRIG1
        0x4D, 0x00, 0xE8, 0x4D, 0x01, 0xE8, 0x4D, 0x02, 0xE8, 0x4D, 0x03, 0xE8, 0x8D, 0x0B, 0xE8, 0x85, 0xF0,  # ^ the pots; POTGO
        0xA0, 0x00, 0x18, 0xB9, 0x00, 0x03, 0x65, 0xF0, 0x2A, 0x45, 0xF0, 0x99, 0x00, 0x03, 0x85, 0xF0, 0xC8, 0xD0, 0xF0,  # stir
        0x8D, 0x1A, 0xC0, 0x4C, 0x1E, 0x80])  # COLBK; again
    rom = bytearray(16384)
    rom[0:len(code)] = code
    rom[0x3FFE:0x4000] = bytes([0x00, 0x80])
    return bytes(rom)


def cp1610(words: list) -> bytes:
    """Intellivision words, as its files keep them: big-endian, 16 bits each."""
    return b"".join(w.to_bytes(2, "big") for w in words)


def intv_exec() -> bytes:
    """A stand-in for the Intellivision's own startup program, written here: MVII #$5000,R7, a jump to the cartridge."""
    return padded(cp1610([0x2BF, 0x5000]), 8192)


def stir_intv() -> bytes:
    """Intellivision, for the online test: both hand controllers ($1FE, $1FF) read again and again, stirred into 64 words at
    $0300. Not tied to the frame: the same program with the same buttons is the same on every device anyway."""
    words = [0x003,                                  # DIS
             0x2BC, 0x0300, 0x1C0, 0x2B9, 64,        # MVII #$300,R4; CLRR R0; MVII #64,R1
             0x260, 0x011, 0x22C, 3]                 # clear: MVO@ R0,R4; DECR R1; BNEQ clear
    main = 0x5000 + len(words)
    words += [0x280, 0x01FE, 0x281, 0x01FF, 0x041, 0x1C8,  # MVI $1FE,R0; MVI $1FF,R1; SWAP R1; XORR R1,R0
              0x2BC, 0x0300, 0x2BD, 0x0300, 0x2BA, 64]     # MVII #$300,R4; MVII #$300,R5; MVII #64,R2
    stir = 0x5000 + len(words)
    words += [0x2A1, 0x0C1, 0x051, 0x1C1, 0x269, 0x088, 0x012]  # MVI@ R4,R1; ADDR R0,R1; RLC R1; XORR R0,R1; MVO@ R1,R5; MOVR R1,R0; DECR R2
    at = 0x5000 + len(words)
    words += [0x22C, at + 1 - stir]                  # BNEQ stir
    at = 0x5000 + len(words)
    words += [0x220, at + 1 - main]                  # B main
    return padded(cp1610(words), 16384)


def neo_swapped(data: bytes) -> bytes:
    """The Neo Geo's 68000 code as its files keep it: each 16-bit word with its two bytes swapped."""
    out = bytearray(data)
    out[0::2], out[1::2] = data[1::2], data[0::2]
    return bytes(out)


def neo_bios() -> bytes:
    """A stand-in for the Neo Geo's startup program (the AES's, which needs no other file), written here: 68000 code at
    $C00000 that only starts the cartridge's program at $200, with interrupts off."""
    import struct
    bios = bytearray(0x20000)
    struct.pack_into(">II", bios, 0, 0x0010F300, 0x00C00100)  # stack, entry
    bios[0x100:0x106] = bytes.fromhex("4EF900000200")      # jmp $200.l
    return neo_swapped(bytes(bios))


def neo_bios_zip() -> bytes:
    """aes.zip as the emulator opens it: the startup program under the names of the American and Japanese ones, and the
    zoom table (000-lo.lo), which this program never uses."""
    import io
    import zipfile
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for name in ("neo-epo.bin", "neo-po.bin"):
            info = zipfile.ZipInfo(name, (2026, 1, 1, 0, 0, 0))
            z.writestr(info, neo_bios(), zipfile.ZIP_DEFLATED)
        z.writestr(zipfile.ZipInfo("000-lo.lo", (2026, 1, 1, 0, 0, 0)), bytes(0x10000), zipfile.ZIP_DEFLATED)
    return out.getvalue()


def stir_neo() -> bytes:
    """Neo Geo, for the online test, as a .neo file: the 68000 reads both joysticks, Start and Select and the sound
    processor's answer again and again, sends each mix to the sound processor, and stirs it into 256 bytes of memory with
    a multiplication and a rotation. The Z80 answers each code and sets the first sound channel's pitch with it. Interrupts
    stay off; the watchdog is fed every time round."""
    import struct
    p = bytearray(0x20000)
    code = bytes.fromhex(
        "46FC2700"          # move.w #$2700,sr
        "41F900100000"      # lea $100000,a0
        "3E3C3FFF"          # move.w #$3FFF,d7
        "4298"              # clr: clr.l (a0)+
        "51CFFFFC"          # dbra d7,clr (all 64 KB of memory)
        "7000720074007600780 07A007C00".replace(" ", "") +  # moveq #0,d0 to d6
        "43F900100100"      # lea $100100,a1
        # loop:
        "13C000300001"      # move.b d0,$300001 (the watchdog)
        "123900300000"      # move.b $300000,d1 (player 1)
        "143900340000"      # move.b $340000,d2 (player 2)
        "B501"              # eor.b d2,d1
        "143900380000"      # move.b $380000,d2 (Start and Select)
        "B501"              # eor.b d2,d1
        "143900320000"      # move.b $320000,d2 (the Z80's answer)
        "B501"              # eor.b d2,d1
        "13C100320000"      # move.b d1,$320000 (to the Z80)
        "024100FF"          # andi.w #$FF,d1
        "C8FC4E6D"          # mulu.w #$4E6D,d4
        "D841"              # add.w d1,d4
        "DA84"              # add.l d4,d5
        "E69D"              # ror.l #3,d5
        "3006"              # move.w d6,d0
        "024000FF"          # andi.w #$FF,d0
        "13850000"          # move.b d5,0(a1,d0.w)
        "5246"              # addq.w #1,d6
    )
    loop = 0x200 + code.index(bytes.fromhex("13C000300001"))
    code += bytes.fromhex("6000") + struct.pack(">h", loop - (0x200 + len(code) + 2))  # bra.w loop
    p[0x200:0x200 + len(code)] = code
    m = bytearray(0x10000)
    z80 = bytes([0xF3, 0x31, 0xFF, 0xFF,               # DI ; LD SP,$FFFF
                 0x3E, 0x07, 0xD3, 0x04, 0x3E, 0x3E, 0xD3, 0x05,  # mixer: tone A only
                 0x3E, 0x08, 0xD3, 0x04, 0x3E, 0x0F, 0xD3, 0x05,  # channel A loudest
                 0xDB, 0x00,                           # loop: IN A,($00) (the 68000's code)
                 0xD3, 0x0C,                           # OUT ($0C),A (the answer)
                 0x47, 0x3E, 0x00, 0xD3, 0x04,         # LD B,A ; LD A,0 ; OUT ($04),A
                 0x78, 0xD3, 0x05,                     # LD A,B ; OUT ($05),A (channel A's pitch)
                 0x18, 0xF2])                          # JR loop
    m[:len(z80)] = z80
    m[0x66:0x68] = bytes([0xED, 0x45])                 # the code's NMI: RETN
    s, v, c = bytes(0x20000), bytes(0x10000), bytes(0x100000)
    head = bytearray(4096)
    head[:4] = b"NEO\x01"
    struct.pack_into("<6I4I", head, 4, len(p), len(s), len(m), len(v), 0, len(c), 2026, 0, 0, 0x999)
    head[44:44 + 21] = b"KESTREL LAB STIR TEST"
    return bytes(head) + neo_swapped(bytes(p)) + s + bytes(m) + v + c


def stir_msx() -> bytes:
    """An MSX cartridge for C-BIOS: reads joystick 1 through the sound chip and keyboard row 8 through the PPI, stirs them into
    a byte kept in the RAM at $C000, and plays it as the sound chip's first tone."""
    code = bytes.fromhex(
        "F3" "3180F3"                      # di; ld sp,$F380
        "2100C0" "1101C0" "01FF1F" "3600" "EDB0"   # clear $C000-$DFFF
        "0E00" "0600"                      # ld c,0; ld b,0
        # loop:
        "3E0F" "D3A0" "DBA2" "E6BF" "D3A1" # register 15: joystick port 1
        "3E0E" "D3A0" "DBA2"               # register 14: its lines
        "A9" "4F"                          # xor c; ld c,a
        "DBAA" "E6F0" "F608" "D3AA" "DBA9" # keyboard row 8
        "81" "07" "07" "07" "C6" "35" "4F" # add a,c; rlca x3; add a,$35; ld c,a
        "26C0" "68" "71" "04"              # ld h,$C0; ld l,b; ld (hl),c; inc b
        "3E00" "D3A0" "79" "D3A1"          # tone A's pitch
        "3E07" "D3A0" "3EBE" "D3A1"        # mixer: tone A on, port B out, port A in
        "3E08" "D3A0" "3E0F" "D3A1"        # tone A's volume
    )
    loop = 0x10 + 1 + 3 + 3 + 3 + 3 + 2 + 2 + 2 + 2
    end = 0x10 + len(code) + 2
    code += bytes([0x18, (loop - end) & 0xFF])  # jr loop
    rom = bytearray(0x4000)
    rom[0:4] = b"AB\x10\x40"                    # the cartridge's mark and where it starts ($4010)
    rom[0x10:0x10 + len(code)] = code
    return bytes(rom)


def stir_mcd() -> bytes:
    """Sega CD, for the online test, as a disc image (.iso): the header the emulator's own startup program reads, then two
    programs of ours. The main processor's reads both joypads and the sub processor's last answer, passes each mix to the
    sub processor and stirs it into 256 bytes of memory; the sub processor's stirs what it is given into memory of its own
    and answers with it. Both multiply and rotate. Sega's security code isn't included."""
    import struct

    def stirring(read: str, write: str, buffer: int, multiplier: int, rotate: str) -> bytes:
        """Clears 4 KB at `buffer` and the registers, then loops: `read` into d1, mixed in, `write` out, a byte stored."""
        code = bytes.fromhex(
            "41F9" + "%08X" % buffer +   # lea buffer,a0
            "3E3C03FF"                   # move.w #$3FF,d7
            "4298"                       # clr.l (a0)+
            "51CFFFFC"                   # dbra d7,*-2
            "70007200740076007800 7A007C00".replace(" ", "") +  # moveq #0,d0 to d6
            "43F9" + "%08X" % buffer)    # lea buffer,a1
        loop = len(code)
        code += bytes.fromhex(read + "024100FF" + "C8FC%04X" % multiplier + "D841" "DA84" + rotate +
                              "3006" "024000FF" "13850000" "5246" + write)
        return code + bytes.fromhex("6000") + struct.pack(">h", loop - (len(code) + 2))

    main = bytes.fromhex("46FC2700") + stirring(
        "123900A10003"     # move.b $A10003,d1 (joypad 1)
        "143900A10005"     # move.b $A10005,d2 (joypad 2)
        "B501"             # eor.b d2,d1
        "143900A12021"     # move.b $A12021,d2 (the sub processor's answer)
        "B501",            # eor.b d2,d1
        "33C100A12010",    # move.w d1,$A12010 (to the sub processor)
        0xFF8000, 0x4E6D, "E69D")  # ror.l #3,d5
    sub = stirring(
        "323900FF8010",    # move.w $FF8010,d1 (from the main processor)
        "33C500FF8020",    # move.w d5,$FF8020 (the answer)
        0x10000, 0x3D09, "EB9D")   # rol.l #5,d5
    # The sub program's header: its name, then where its four entry points are, after it.
    head = bytearray(0x20)
    head[:12] = b"MAIN       \0"
    struct.pack_into(">HHIIII", head, 12, 0x100, 0, 0, 0, 0x20, 0)
    entries = 10  # four offsets and the zero after them; an RTS (init, interrupt, user) follows, then the program
    sp = bytes(head) + struct.pack(">5H", entries, entries + 2, entries, entries, 0) + bytes.fromhex("4E75") + sub
    disc = bytearray(0x8000)
    disc[0:16] = b"SEGADISCSYSTEM  "
    disc[0x10:0x1C] = b"KESTRELLAB \0"
    struct.pack_into(">HH", disc, 0x1C, 1, 0x100)
    disc[0x20:0x2C] = b"KESTRELLAB \0"
    struct.pack_into(">IIII", disc, 0x30, 0x200, 0x600, 0, 0)  # the main program: where it is, how long
    struct.pack_into(">IIII", disc, 0x40, 0x800, 0x800, 0, 0)  # the sub program
    disc[0x50:0x100] = b" " * 0xB0
    disc[0x100:0x200] = (b"SEGA MEGA DRIVE " + b"(C)KESTREL 2026 " + b"KESTREL LAB STIR TEST".ljust(48) +
                         b"KESTREL LAB STIR TEST".ljust(48) + b"GM 00000000-00  " + b"J".ljust(16) + b" " * 80 + b"U".ljust(16))
    disc[0x200:0x200 + len(main)] = main
    disc[0x800:0x800 + len(sp)] = sp
    return bytes(disc)



def stir_ps1() -> bytes:
    """PlayStation, for the online test, as a PS-X EXE the emulator starts with its own replacement BIOS (no player's file):
    reads both controllers through the serial port, again and again, and stirs them into 256 words at $80100000 with a
    multiplication, sums of 16.16 fractions and a fractional multiplication; plays the mix as the first voice's pitch.
    Not tied to the frame, so it must run on the interpreter everywhere (pcsx_rearmed_drc disabled)."""
    import struct
    R = dict(zero=0, v0=2, v1=3, a0=4, a1=5, a2=6, t0=8, t1=9, t2=10, t3=11, t4=12, t5=13, t6=14, t7=15, s0=16, s1=17, s2=18,
             s3=19, s4=20, s5=21, s6=22, s7=23, t8=24, t9=25, ra=31)
    prog = []  # words, or ("label", name), or (kind, fields, label) to be resolved

    def r(funct, rd=0, rs=0, rt=0, sh=0): prog.append((R[rs] if isinstance(rs, str) else rs) << 21 | (R[rt] if isinstance(rt, str) else rt) << 16
                                                     | (R[rd] if isinstance(rd, str) else rd) << 11 | sh << 6 | funct)
    def i(op, rt, rs, imm): prog.append(op << 26 | R[rs] << 21 | R[rt] << 16 | (imm & 0xFFFF))
    def label(name): prog.append(("label", name))
    def branch(op, rs, rt, to): prog.append(("b", op << 26 | R[rs] << 21 | R[rt] << 16, to)); prog.append(0)  # with its delay slot
    def jal(to): prog.append(("j", 3 << 26, to)); prog.append(0)
    def li(reg, value): i(0x0F, reg, "zero", value >> 16); i(0x0D, reg, reg, value & 0xFFFF)
    def addu(d, s, t): r(0x21, d, s, t)
    def addiu(t, s, imm): i(0x09, t, s, imm)
    def sh(t, off): i(0x29, t, "s0", off)
    def nop(): prog.append(0)

    i(0x0F, "s0", "zero", 0x1F80)                       # lui s0, $1F80: the hardware's registers
    i(0x0F, "s1", "zero", 0x8010)                       # lui s1, $8010: our 256 words
    addiu("t0", "zero", 256); addu("t1", "s1", "zero")
    label("clear"); i(0x2B, "zero", "t1", 0); addiu("t0", "t0", -1); prog.append(("b", 5 << 26 | R["t0"] << 21, "clear")); addiu("t1", "t1", 4)
    for value in (0x00000000, 0x03000000, 0x08000001, 0x06C60260, 0x07042018, 0x05000000):
        li("t1", value); i(0x2B, "t1", "s0", 0x1814)    # GP1: reset, display on, 320x240, ranges, start
    for value in (0xE1000400, 0x02FF0000, 0x00000000, 0x00F00140):
        li("t1", value); i(0x2B, "t1", "s0", 0x1810)    # GP0: fill the picture blue
    for at, value in ((0x1DAA, 0xC000), (0x1D80, 0x3FFF), (0x1D82, 0x3FFF), (0x1C00, 0x3FFF), (0x1C02, 0x3FFF),
                      (0x1C04, 0x1000), (0x1C06, 0x0200), (0x1C08, 0x00FF), (0x1D88, 0x0001),   # sound on, voice 0 keyed on
                      (0x1048, 0x000D), (0x104E, 0x0088), (0x104A, 0x0040), (0x104A, 0x0000)):  # the serial port, reset
        addiu("t1", "zero", value) if value < 0x8000 else li("t1", value); sh("t1", at)
    li("s2", 0x12345678); addu("s3", "zero", "zero"); li("s4", 0x00010000)
    label("loop")
    addiu("a1", "zero", 0x0003); jal("pad"); addu("s5", "v0", "zero")       # the first controller
    addiu("a1", "zero", 0x2003); jal("pad"); addu("s6", "v0", "zero")       # the second
    i(0x2B, "s5", "s1", 0x400); i(0x2B, "s6", "s1", 0x404)                  # both, after the 256 words, to be seen
    li("t0", 0x41C64E6D); r(0x19, rs="s2", rt="t0"); r(0x12, "t1"); nop(); nop()   # multu, mflo
    addu("s2", "t1", "s5")                              # x = x * $41C64E6D + first
    i(0x0C, "t2", "s2", 0xFFFF); addu("s4", "s4", "t2") # y += the low half of x, as a fraction
    r(0x00, "t3", rt="s6", sh=8); addu("s4", "s4", "t3")  # y += second / 256
    li("t4", 0x00018000); r(0x19, rs="s4", rt="t4"); r(0x12, "t5"); r(0x10, "t6")  # y * 1.5 in 16.16
    r(0x02, "t5", rt="t5", sh=16); r(0x00, "t6", rt="t6", sh=16); r(0x25, "t7", "t5", "t6")
    i(0x0C, "t8", "s3", 0xFF); r(0x00, "t8", rt="t8", sh=2); addu("t8", "t8", "s1")
    i(0x23, "t9", "t8", 0); addu("t0", "s2", "t7"); r(0x26, "t9", "t9", "t0"); i(0x2B, "t9", "t8", 0)  # word ^= x + y * 1.5
    r(0x02, "t1", rt="s2", sh=18); sh("t1", 0x1C04)    # the mix as the voice's pitch
    addiu("s3", "s3", 1)
    branch(4, "zero", "zero", "loop")
    # pad: a1 the port's control value; v0 the 16 buttons. Speaks to the controller byte by byte.
    label("pad"); addu("s7", "ra", "zero"); sh("a1", 0x104A)
    for byte in (0x01, 0x42, 0x00):
        addiu("a0", "zero", byte); jal("xfer")
    addiu("a0", "zero", 0); jal("xfer"); addu("a2", "v0", "zero")
    addiu("a0", "zero", 0); jal("xfer")
    r(0x00, "v0", rt="v0", sh=8); r(0x25, "v0", "v0", "a2"); sh("zero", 0x104A)
    r(0x08, rs="s7"); nop()                             # jr s7
    # xfer: sends a0, waits a bounded time for the answer; v0 the byte, or $FF when none came.
    label("xfer"); i(0x28, "a0", "s0", 0x1040); addiu("t9", "zero", 2000)
    label("wait"); i(0x25, "v1", "s0", 0x1044); nop(); i(0x0C, "v1", "v1", 2)
    prog.append(("b", 5 << 26 | R["v1"] << 21, "got")); addiu("t9", "t9", -1)
    branch(5, "t9", "zero", "wait")
    i(0x23, "v1", "s1", 0x408); nop(); addiu("v1", "v1", 1); i(0x2B, "v1", "s1", 0x408)   # count the bytes that never came
    addiu("v0", "zero", 0xFF); r(0x08, rs="ra"); nop()
    label("got"); i(0x24, "v0", "s0", 0x1040); nop(); i(0x0D, "v1", "a1", 0x10); sh("v1", 0x104A)   # acknowledge
    r(0x08, rs="ra"); nop()

    base, labels, at = 0x80010000, {}, 0
    for item in prog:
        if isinstance(item, tuple) and item[0] == "label": labels[item[1]] = base + at * 4
        else: at += 1
    words, at = [], 0
    for item in prog:
        if isinstance(item, tuple) and item[0] == "label": continue
        here = base + at * 4
        if isinstance(item, tuple):
            kind, word, to = item
            word |= (((labels[to] - here - 4) >> 2) & 0xFFFF) if kind == "b" else ((labels[to] >> 2) & 0x3FFFFFF)
            item = word
        words.append(item); at += 1
    code = b"".join(struct.pack("<I", w) for w in words)
    code += bytes(-len(code) % 0x800)
    header = bytearray(0x800)
    header[0:8] = b"PS-X EXE"
    struct.pack_into("<IIIIII", header, 0x10, base, 0, base, len(code), 0, 0)
    struct.pack_into("<II", header, 0x30, 0x801FFF00, 0)
    header[0x4C:0x4C + 55] = b"Sony Computer Entertainment Inc. for North America area"
    return bytes(header) + code


def stir_n64() -> bytes:
    """Nintendo 64, for the online test: the cartridge's boot code, run where the console starts it, reads all four
    controllers through the PIF again and again and stirs the first two into 256 words at $00200000 with a multiplication,
    a 16.16 fractional multiplication and single-precision fractions (multiplied and added, rounded back to whole numbers);
    feeds those words to the sound chip; shows a blue picture. Not tied to the frame."""
    import struct
    R = dict(zero=0, v0=2, v1=3, a0=4, a1=5, t0=8, t1=9, t2=10, t3=11, t4=12, t5=13, t6=14, t7=15, s0=16, s1=17, s2=18,
             s3=19, s4=20, s5=21, s6=22, s7=23, t8=24, t9=25)
    prog = []

    def reg(x): return R[x] if isinstance(x, str) else x
    def r(funct, rd=0, rs=0, rt=0, sh=0): prog.append(reg(rs) << 21 | reg(rt) << 16 | reg(rd) << 11 | sh << 6 | funct)
    def i(op, rt, rs, imm): prog.append(op << 26 | reg(rs) << 21 | reg(rt) << 16 | (imm & 0xFFFF))
    def label(name): prog.append(("label", name))
    def branch(op, rs, rt, to): prog.append(("b", op << 26 | reg(rs) << 21 | reg(rt) << 16, to)); prog.append(0)
    def li(rg, value): i(0x0F, rg, "zero", value >> 16); i(0x0D, rg, rg, value & 0xFFFF)
    def addu(d, s, t): r(0x21, d, s, t)
    def addiu(t, s, imm): i(0x09, t, s, imm)
    def lw(t, off, base): i(0x23, t, base, off)
    def sw(t, off, base): i(0x2B, t, base, off)
    def nop(): prog.append(0)
    def mtc1(t, fs): prog.append(0x44800000 | reg(t) << 16 | fs << 11)
    def mfc1(t, fs): prog.append(0x44000000 | reg(t) << 16 | fs << 11)
    def fop(funct, fd, fs, ft=0, fmt=0x10): prog.append(0x44000000 | fmt << 21 | ft << 16 | fs << 11 | fd << 6 | funct)
    def fconst(fr, bits): li("t9", bits); mtc1("t9", fr)

    def si_wait():  # until the serial interface is idle, at most a bounded time
        n = len([p for p in prog if isinstance(p, tuple) and p[0] == "label"])
        addiu("t9", "zero", 4000)
        label(f"si{n}"); lw("v1", 0x18, "s7"); nop(); i(0x0C, "v1", "v1", 3)
        branch(4, "v1", "zero", f"sd{n}")
        addiu("t9", "t9", -1)
        branch(5, "t9", "zero", f"si{n}")
        label(f"sd{n}")

    prog.append(0x44C0F800)                                    # ctc1 zero, fcr31: round to nearest, no traps
    li("s0", 0xA0200000)                                       # our 256 words, then both pads
    li("s1", 0xA0300000)                                       # the PIF's commands, then its answers
    li("s7", 0xA4800000)                                       # the serial interface
    addiu("t0", "zero", 256); addu("t1", "s0", "zero")
    label("clear"); sw("zero", 0, "t1"); addiu("t0", "t0", -1); prog.append(("b", 5 << 26 | R["t0"] << 21, "clear")); addiu("t1", "t1", 4)
    # Read four controllers: (FF 01 04 01, 4 bytes of answer) each, then the end, and the PIF's "go" in its last byte.
    for at, value in enumerate([0xFF010401, 0xFFFFFFFF] * 4 + [0xFE000000, 0, 0, 0, 0, 0, 0, 1]):
        li("t1", value); sw("t1", at * 4, "s1")
    # The picture: a 320x240 16-bit framebuffer at $00100000, blue.
    li("t0", 0xA0100000); li("t1", 0x003F003F); li("t2", 0x9600)
    label("fill"); sw("t1", 0, "t0"); addiu("t2", "t2", -1); prog.append(("b", 5 << 26 | R["t2"] << 21, "fill")); addiu("t0", "t0", 4)
    li("t3", 0xA4400000)
    for register, value in [(0x00, 0x00003202), (0x04, 0x00100000), (0x08, 320), (0x0C, 2), (0x14, 0x03E52239), (0x18, 0x20D),
                            (0x1C, 0x00000C15), (0x20, 0x0C150C15), (0x24, 0x006C02EC), (0x28, 0x002501FF), (0x2C, 0x000E0204),
                            (0x30, 0x200), (0x34, 0x400)]:
        li("t1", value); sw("t1", register, "t3")
    li("s6", 0xA4500000)                                       # the sound interface: 32 kHz, 16-bit
    addiu("t1", "zero", 1520); sw("t1", 0x10, "s6"); addiu("t1", "zero", 15); sw("t1", 0x14, "s6"); addiu("t1", "zero", 1); sw("t1", 0x08, "s6")
    li("s2", 0x12345678); addu("s3", "zero", "zero"); li("s4", 0x00010000)
    mtc1("zero", 6); fop(0x20, 6, 6, fmt=0x14)                 # the running fraction: 0.0
    fconst(8, 0x3F000000); fconst(10, 0x3A83126F); fconst(12, 0x3E800000); fconst(14, 0x43800000)  # 0.5, 0.001, 0.25, 256
    label("loop")
    si_wait(); li("t1", 0x00300000); sw("t1", 0, "s7"); li("t1", 0x1FC007C0); sw("t1", 0x10, "s7")   # commands to the PIF
    si_wait(); li("t1", 0x00300040); sw("t1", 0, "s7"); li("t1", 0x1FC007C0); sw("t1", 0x04, "s7")   # its answers back
    si_wait(); sw("zero", 0x18, "s7")                          # (and its interrupt cleared)
    lw("s5", 0x44, "s1"); lw("s6", 0x4C, "s1")                 # first and second: buttons, stick x and y
    sw("s5", 0x400, "s0"); sw("s6", 0x404, "s0")
    li("t0", 0x41C64E6D); r(0x19, rs="s2", rt="t0"); r(0x12, "t1"); nop(); nop()     # multu, mflo
    addu("s2", "t1", "s5")                                     # x = x * $41C64E6D + first
    i(0x0C, "t2", "s2", 0xFFFF); addu("s4", "s4", "t2")        # y += the low half of x, as a fraction
    r(0x02, "t3", rt="s6", sh=8); addu("s4", "s4", "t3")       # y += second / 256
    li("t4", 0x00018000); r(0x19, rs="s4", rt="t4"); r(0x12, "t5"); r(0x10, "t6")  # y * 1.5 in 16.16
    r(0x02, "t5", rt="t5", sh=16); r(0x00, "t6", rt="t6", sh=16); r(0x25, "t7", "t5", "t6")
    i(0x0C, "t1", "s5", 0xFFFF); mtc1("t1", 0); fop(0x20, 0, 0, fmt=0x14)       # f0 = the first's buttons
    mtc1("t2", 2); fop(0x20, 2, 2, fmt=0x14)                   # f2 = the low half of x
    fop(0x02, 6, 6, 8); fop(0x02, 4, 0, 10); fop(0x00, 6, 6, 4)  # f = f * 0.5 + buttons * 0.001
    fop(0x02, 4, 2, 12); fop(0x00, 6, 6, 4)                    #     + low half * 0.25
    fop(0x02, 4, 6, 14); fop(0x0D, 4, 4); mfc1("t1", 4)        # whole number of f * 256
    addu("t7", "t7", "t1")
    i(0x0C, "t8", "s3", 0xFF); r(0x00, "t8", rt="t8", sh=2); addu("t8", "t8", "s0")
    lw("t9", 0, "t8"); addu("t0", "s2", "t7"); r(0x26, "t9", "t9", "t0"); sw("t9", 0, "t8")  # word ^= x + y * 1.5 + f * 256
    li("t0", 0xA4500000); lw("t1", 0x0C, "t0"); nop()        # the sound chip takes the words while it has room
    r(0x02, "t1", rt="t1", sh=31)
    branch(5, "t1", "zero", "full")
    li("t1", 0x00200000); sw("t1", 0, "t0"); addiu("t1", "zero", 0x400); sw("t1", 4, "t0")
    label("full")
    addiu("s3", "s3", 1)
    branch(4, "zero", "zero", "loop")

    base, labels, at = 0xA4000040, {}, 0
    for item in prog:
        if isinstance(item, tuple) and item[0] == "label": labels[item[1]] = base + at * 4
        else: at += 1
    words, at = [], 0
    for item in prog:
        if isinstance(item, tuple) and item[0] == "label": continue
        here = base + at * 4
        if isinstance(item, tuple):
            item = item[1] | (((labels[item[2]] - here - 4) >> 2) & 0xFFFF)
        words.append(item); at += 1
    assert len(words) * 4 <= 0xFC0, "the boot code must fit in the first 4 KB"
    rom = bytearray(0x100000)
    struct.pack_into(">IIII", rom, 0, 0x80371240, 0x0000000F, 0x80000400, 0x00001444)
    rom[0x20:0x34] = b"KESTREL ONLINE TEST".ljust(20)
    rom[0x3B:0x3F] = b"NKOE"
    for n, word in enumerate(words):
        struct.pack_into(">I", rom, 0x40 + n * 4, word)
    return bytes(rom)


def stir_saturn_bios() -> bytes:
    """Saturn, for the online test: stands in for the console's startup program (as saturn_bios) and is the program. SH-2
    code that asks the SMPC for both pads again and again (INTBACK, peripherals only) and stirs them into 256 words at
    $06004000 with a multiplication and a 16.16 fractional multiplication (DMULS.L); plays the mix as the first sound
    slot's pitch; shows a blue back screen. The disc beside it is the self-test's, and is never read."""
    prog = []  # halfwords, ("lit", n, value), ("label", name), ("bf"/"bt"/"bra", name)
    pool = []

    def op(word): prog.append(word)
    def lit(n, value):
        if value not in pool: pool.append(value)
        prog.append(("lit", n, pool.index(value)))
    def label(name): prog.append(("label", name))
    def mov(m, n): op(0x6003 | n << 8 | m << 4)
    def movi(n, imm): op(0xE000 | n << 8 | (imm & 0xFF))
    def stb(m, n): op(0x2000 | n << 8 | m << 4)       # MOV.B Rm,@Rn
    def stw(m, n): op(0x2001 | n << 8 | m << 4)
    def stl(m, n): op(0x2002 | n << 8 | m << 4)
    def ldb(m, n): op(0x6000 | n << 8 | m << 4)       # MOV.B @Rm,Rn
    def ldl(m, n): op(0x6002 | n << 8 | m << 4)
    def add(m, n): op(0x300C | n << 8 | m << 4)
    def addi(n, imm): op(0x7000 | n << 8 | (imm & 0xFF))
    def poke(address, value, size):
        lit(1, address); lit(0, value) if not -128 <= value < 128 else movi(0, value)
        {1: stb, 2: stw, 4: stl}[size](0, 1)
    def wait_sf(name):
        lit(1, 0x20100063); label(name); ldb(1, 0); op(0xC801)   # TST #1,R0
        op(("bf", name))

    vdp2 = 0x25F80000
    for address, value, size in ((vdp2 + 0x20, 0, 2), (vdp2 + 0xAC, 0, 2), (vdp2 + 0xAE, 0, 2), (0x25E00000, 0x7C00, 2), (vdp2, 0x8000, 2)):
        poke(address, value, size)
    slot = 0x25B00000                                   # the sound chip's first slot, looping 256 samples
    for address, value in ((0x25B00400, 0x000F), (slot + 0x04, 0), (slot + 0x06, 0x0100), (slot + 0x0A, 0x001F), (slot + 0x0C, 0),
                           (slot + 0x16, 0xE000), (slot, 0x1820)):
        poke(address, value, 2)
    lit(8, 0x26004000)                                  # our 256 words
    lit(9, 0x20100000)                                  # the SMPC
    mov(8, 1); movi(2, 0); lit(3, 256)
    label("clear"); stl(2, 1); addi(1, 4); op(0x4310)   # DT R3
    op(("bf", "clear"))
    lit(10, 0x12345678); movi(12, 0); lit(11, 0x00010000); lit(14, 0x41C64E6D); lit(7, 0x00018000)
    label("loop")
    wait_sf("sf1")
    movi(0, 1); stb(0, 1)                               # SF set: a command follows
    poke(0x20100001, 0x00, 1); poke(0x20100003, 0x0A, 1); poke(0x20100005, 0xF0, 1)   # pads only, 15-byte mode, no wait
    poke(0x2010001F, 0x10, 1)                           # INTBACK
    wait_sf("sf2")
    lit(1, 0x20100025); ldb(1, 4); op(0x644C)           # EXTU.B R4,R4: the first's high byte
    lit(1, 0x20100027); ldb(1, 2); op(0x622C); op(0x4418); add(2, 4)   # << 8, + low byte: R4 the first
    lit(1, 0x2010002D); ldb(1, 5); op(0x655C)
    lit(1, 0x2010002F); ldb(1, 2); op(0x622C); op(0x4518); add(2, 5)   # R5 the second
    lit(1, 0x26004400); stl(4, 1); addi(1, 4); stl(5, 1)
    op(0x0007 | 10 << 8 | 14 << 4); op(0x001A | 10 << 8); add(4, 10)   # x = x * $41C64E6D + first
    op(0x600D | 1 << 8 | 10 << 4); add(1, 11)          # y += the low half of x, as a fraction
    mov(5, 1); op(0x4118); add(1, 11)                   # y += second * 256
    op(0x300D | 11 << 8 | 7 << 4); op(0x000A | 1 << 8); op(0x001A | 2 << 8); op(0x200D | 2 << 8 | 1 << 4)  # y * 1.5 in 16.16
    mov(12, 0); op(0xC9FF); op(0x4008); add(8, 0)       # the word: count & 255, times 4
    ldl(0, 3); mov(10, 6); add(2, 6); op(0x200A | 3 << 8 | 6 << 4); stl(3, 0)   # word ^= x + y * 1.5
    mov(10, 0); op(0x4029); op(0x4009); lit(1, slot + 0x10); stw(0, 1)  # the mix as the slot's pitch
    addi(12, 1)
    op(("bra", "loop")); op(0x0009)

    labels, at = {}, 0
    for item in prog:
        if isinstance(item, tuple) and item[0] == "label": labels[item[1]] = at
        else: at += 1
    start = (at + 1) // 2 * 2
    out, at = bytearray(), 0
    for item in prog:
        if isinstance(item, tuple):
            kind = item[0]
            if kind == "label": continue
            if kind == "lit":
                disp = ((start + item[2] * 2) * 2 - (at * 2 & ~3) - 4) // 4
                assert 0 <= disp < 256
                item = 0xD000 | item[1] << 8 | disp
            else:
                disp = labels[item[1]] - at - 2
                if kind == "bra": assert -2048 <= disp < 2048; item = 0xA000 | (disp & 0xFFF)
                else: assert -128 <= disp < 128; item = (0x8B00 if kind == "bf" else 0x8900) | (disp & 0xFF)
        out += item.to_bytes(2, "big"); at += 1
    code = bytes(out.ljust(start * 2, b"\0")) + b"".join(word.to_bytes(4, "big") for word in pool)
    rom = bytearray(0x80000)
    for where, value in ((0, 0x200), (4, 0x06002000), (8, 0x200), (12, 0x06002000)):
        rom[where:where + 4] = value.to_bytes(4, "big")
    rom[0x200:0x200 + len(code)] = code
    return bytes(rom)



def stir_gamecube() -> bytes:
    """GameCube, for the online test: a program (.dol) that polls both controllers through the serial interface again and
    again and stirs them into 256 words at $80300000 with a multiplication, a 16.16 fractional multiplication and single-
    precision fractions put together with a fused multiply-add (fmadds); gives those words to the audio DMA; shows a blue
    picture. Not tied to the frame."""
    import struct
    base, picture = 0x80003100, 0x00200000
    code, labels, fixups = [], {}, []

    def w(word): code.append(word)
    def li32(r, value): w(0x3C000000 | r << 21 | (value >> 16) & 0xFFFF); w(0x60000000 | r << 21 | r << 16 | value & 0xFFFF)  # lis; ori
    def stw(s, d, a): w(36 << 26 | s << 21 | a << 16 | d & 0xFFFF)
    def lwz(d, off, a): w(32 << 26 | d << 21 | a << 16 | off & 0xFFFF)
    def sth(s, d, a): w(44 << 26 | s << 21 | a << 16 | d & 0xFFFF)
    def lfs(f, d, a): w(48 << 26 | f << 21 | a << 16 | d & 0xFFFF)
    def stfd(f, d, a): w(54 << 26 | f << 21 | a << 16 | d & 0xFFFF)
    def addi(d, a, imm): w(14 << 26 | d << 21 | a << 16 | imm & 0xFFFF)
    def x31(d, a, b, xo): w(31 << 26 | d << 21 | a << 16 | b << 11 | xo << 1)
    def add(d, a, b): x31(d, a, b, 266)
    def mullw(d, a, b): x31(d, a, b, 235)
    def mulhwu(d, a, b): x31(d, a, b, 11)
    def xor(a, s, b): x31(s, a, b, 316)
    def orr(a, s, b): x31(s, a, b, 444)
    def rlwinm(a, s, sh, mb, me): w(21 << 26 | s << 21 | a << 16 | sh << 11 | mb << 6 | me << 1)
    def a59(d, a, b, c, xo): w(59 << 26 | d << 21 | a << 16 | b << 11 | c << 6 | xo << 1)
    def label(name): labels[name] = len(code)
    def b(name): fixups.append((len(code), name)); w(18 << 26)

    li32(3, 0xCC002000)                          # the picture, as in gamecube()
    for at, value in ((0x04, 0x476901AD), (0x08, 0x02EA5140), (0x0C, 0x00030018), (0x10, 0x00020019), (0x14, 0x410C410C), (0x18, 0x40ED40ED),
                      (0x1C, picture), (0x24, picture + 1280), (0x48, 0x28500100), (0x00, 0x0F060001)):
        li32(4, value); stw(4, at, 3)
    li32(5, 0x80000000 + picture - 4); li32(6, 640 * 480 * 2 // 4); li32(4, 0x1DFF1D6B)
    w(0x7CC903A6); w(0x94850004); w(0x4200FFFC)  # mtctr r6; stwu r4,4(r5); bdnz
    li32(30, 0x80300000)                         # our 256 words, then both pads, then room for fractions
    li32(4, 256); w(0x7C8903A6); li32(4, 0); addi(5, 30, -4)
    w(0x94850004); w(0x4200FFFC)                 # cleared
    li32(31, 0xCC006400)                         # the serial interface: both pads polled, then their answers read
    li32(4, 0x00400300); stw(4, 0x00, 31); stw(4, 0x0C, 31)
    li32(4, 0x001001C0); stw(4, 0x30, 31)        # poll channels 0 and 1
    li32(4, 0x80000000); stw(4, 0x38, 31)        # copy the commands out
    li32(29, 0xCC005000)                         # the audio DMA reads our words
    li32(4, 0x0030); sth(4, 0x30, 29); li32(4, 0x0000); sth(4, 0x32, 29); li32(4, 0x8020); sth(4, 0x36, 29)
    li32(4, 0x3F000000); stw(4, 0x810, 30); lfs(4, 0x810, 30)   # f4 = 0.5
    li32(4, 0x43800000); stw(4, 0x810, 30); lfs(6, 0x810, 30)   # f6 = 256
    li32(4, 0); stw(4, 0x810, 30); lfs(3, 0x810, 30)            # f3 = 0
    li32(20, 0x12345678); li32(21, 0x00010000); li32(22, 0); li32(23, 0x41C64E6D); li32(24, 0x00018000); li32(25, 0x3F800000)
    label("loop")
    lwz(10, 0x04, 31); lwz(11, 0x10, 31)         # first and second: buttons and stick
    stw(10, 0x400, 30); stw(11, 0x404, 30)
    mullw(20, 20, 23); add(20, 20, 10)           # x = x * $41C64E6D + first
    rlwinm(12, 20, 0, 16, 31); add(21, 21, 12)   # y += the low half of x, as a fraction
    rlwinm(12, 11, 24, 8, 31); add(21, 21, 12)   # y += second / 256
    mullw(13, 21, 24); mulhwu(14, 21, 24)        # y * 1.5 in 16.16
    rlwinm(13, 13, 16, 16, 31); rlwinm(14, 14, 16, 0, 15); orr(15, 13, 14)
    rlwinm(12, 20, 0, 9, 31); orr(12, 12, 25); stw(12, 0x810, 30); lfs(1, 0x810, 30)   # f1 in [1, 2) from x
    rlwinm(12, 10, 0, 9, 31); orr(12, 12, 25); stw(12, 0x810, 30); lfs(2, 0x810, 30)   # f2 in [1, 2) from the first
    a59(3, 3, 0, 4, 25)                          # fmuls f3 = f3 * 0.5
    a59(3, 1, 3, 2, 29)                          # fmadds f3 = f1 * f2 + f3, rounded once
    a59(5, 3, 0, 6, 25)                          # fmuls f5 = f3 * 256
    w(63 << 26 | 7 << 21 | 5 << 11 | 15 << 1)    # fctiwz f7, f5
    stfd(7, 0x818, 30); lwz(16, 0x81C, 30)       # its whole number
    rlwinm(12, 22, 2, 22, 29); add(12, 12, 30)   # the word: (count & 255) * 4
    lwz(17, 0, 12); add(18, 20, 15); add(18, 18, 16); xor(17, 17, 18); stw(17, 0, 12)   # word ^= x + y * 1.5 + f * 256
    addi(22, 22, 1)
    b("loop")
    for at, name in fixups:
        code[at] |= ((labels[name] - at) * 4) & 0x3FFFFFC
    body = struct.pack(f">{len(code)}I", *code).ljust(0x800, b"\0")
    head = bytearray(0x100)
    struct.pack_into(">I", head, 0x00, 0x100)
    struct.pack_into(">I", head, 0x48, base)
    struct.pack_into(">I", head, 0x90, len(body))
    struct.pack_into(">I", head, 0xE0, base)
    return bytes(head) + body


NETPLAY = {"atari2600/stir.a26": stir_a26, "colecoVision/stir.col": stir_coleco, "colecoVision/colecovision.rom": coleco_bios,
           "atari5200/stir.a52": stir_a52, "intellivision/stir.int": stir_intv, "intellivision/exec.bin": intv_exec,
           "intellivision/grom.bin": lambda: bytes(2048), "neoGeo/stir.neo": stir_neo, "neoGeo/aes.zip": neo_bios_zip,
           "segaCD/stir.iso": stir_mcd,
           "msx/stir.rom": stir_msx, "ps1/stir.exe": stir_ps1, "n64/stir.z64": stir_n64, "gamecube/stir.dol": stir_gamecube,
           "saturn/stir.cue": lambda: cue("stir.bin", "MODE1/2048"), "saturn/stir.bin": saturn_disc, "saturn/mpr-17933.bin": stir_saturn_bios,
           # The same program as a disc of several files, for the disc key (docs/online-cores.md): a sheet, the data track
           # and a second of an audio track.
           "segaCD/stir2.cue": lambda: b'FILE "stir2 (Track 1).bin" BINARY\r\n  TRACK 01 MODE1/2048\r\n    INDEX 01 00:00:00\r\n'
                                       b'FILE "stir2 (Track 2).bin" BINARY\r\n  TRACK 02 AUDIO\r\n    INDEX 01 00:00:00\r\n',
           "segaCD/stir2 (Track 1).bin": stir_mcd,
           "segaCD/stir2 (Track 2).bin": lambda: bytes((i * 7 + (i >> 9)) & 0xFF for i in range(2352 * 75)),
           "recording.kinp": kinp,
           # The link cable test (SelfTest's "link" part).
           "link/link.gb": gb_link}


if __name__ == "__main__" and sys.argv[1] == "--netplay":
    for name, make in NETPLAY.items():
        path = os.path.join(sys.argv[2], name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(make())
    sys.exit(0)


if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    for name, make in (("nes", nes), ("sfc", snes), ("gb", gb), ("gba", gba), ("md", genesis)):
        with open(os.path.join(out, "selftest." + name), "wb") as f:
            f.write(make())
    for name, make in {**MORE, **COMPUTERS}.items():
        path = os.path.join(out, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "wb") as f:
            f.write(make())
