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


if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    for name, make in (("nes", nes), ("sfc", snes), ("gb", gb), ("gba", gba), ("md", genesis)):
        with open(os.path.join(out, "selftest." + name), "wb") as f:
            f.write(make())
