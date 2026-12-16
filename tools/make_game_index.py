#!/usr/bin/env python3
"""
Builds the game index the app recognises games by, from a checkout of the libretro database
(https://github.com/libretro/libretro-database, CC BY-SA 4.0): its No-Intro and Redump lists, with the release year,
genre and number of players it keeps beside them.

usage: make_game_index.py <libretro-database folder> <out folder>

One file per console, named for the app's id for it (<id>.tsv), a game a line:
    name <tab> year <tab> genre <tab> players <tab> keys
Keys are separated by spaces: "c" and a CRC-32 (a cartridge, or a CD's first track), "s" and a disc's serial in capitals
and digits only. Empty fields are left empty. The output is the database's data rearranged, so it stays CC BY-SA 4.0.
"""
import os
import re
import sys

# Cartridges: the lists keyed by the whole file's CRC-32. The facts are in metadat/<fact>/<the same name>.dat.
CARTRIDGES = {
    'nes': ['Nintendo - Nintendo Entertainment System', 'Nintendo - Family Computer Disk System'],
    'snes': ['Nintendo - Super Nintendo Entertainment System'],
    'genesis': ['Sega - Mega Drive - Genesis'],
    'gb': ['Nintendo - Game Boy'],
    'gbc': ['Nintendo - Game Boy Color'],
    'gba': ['Nintendo - Game Boy Advance'],
    'n64': ['Nintendo - Nintendo 64'],
    'nds': ['Nintendo - Nintendo DS', 'Nintendo - Nintendo DSi'],
    'pcEngine': ['NEC - PC Engine - TurboGrafx 16'],
    'superGrafx': ['NEC - PC Engine SuperGrafx'],
    'atari2600': ['Atari - 2600'],
    'atari5200': ['Atari - 5200'],
    'atari7800': ['Atari - 7800'],
    'lynx': ['Atari - Lynx'],
    'jaguar': ['Atari - Jaguar'],
    'virtualBoy': ['Nintendo - Virtual Boy'],
    'ngp': ['SNK - Neo Geo Pocket', 'SNK - Neo Geo Pocket Color'],
    'wonderSwan': ['Bandai - WonderSwan', 'Bandai - WonderSwan Color'],
    'sg1000': ['Sega - SG-1000'],
    'masterSystem': ['Sega - Master System - Mark III'],
    'gameGear': ['Sega - Game Gear'],
    'colecoVision': ['Coleco - ColecoVision'],
    'intellivision': ['Mattel - Intellivision'],
    'pokemonMini': ['Nintendo - Pokemon Mini'],
    'msx': ['Microsoft - MSX', 'Microsoft - MSX2'],
    'channelF': ['Fairchild - Channel F'],
    'odyssey2': ['Magnavox - Odyssey2'],
    'vectrex': ['GCE - Vectrex'],
    'superCassetteVision': ['Epoch - Super Cassette Vision'],
    'supervision': ['Watara - Supervision'],
    'creatiVision': ['VTech - CreatiVision'],
    'arduboy': ['Arduboy Inc - Arduboy'],
}

# Discs: Redump's lists, keyed by serial and by the first track's CRC-32. Facts where the database has a list for them.
DISCS = {
    'ps1': ('Sony - PlayStation', ['metadat/Sony - PlayStation.dat']),
    'ps2': ('Sony - PlayStation 2', ['metadat/Sony - PlayStation 2.dat']),
    'psp': ('Sony - PlayStation Portable', ['metadat/Sony - PlayStation Portable.dat']),
    'saturn': ('Sega - Saturn', []),
    'segaCD': ('Sega - Mega-CD - Sega CD', []),
    'dreamcast': ('Sega - Dreamcast', []),
    'neoGeoCD': ('SNK - Neo Geo CD', []),
    'gamecube': ('Nintendo - GameCube', ['dat/Nintendo - GameCube.dat']),
    'wii': ('Nintendo - Wii', ['dat/Nintendo - Wii.dat']),
}

# CDs whose first track is also known by its CRC-32, for discs whose serial can't be read. A disc bigger than a CD is
# never read whole to be recognised: its serial says enough.
TRACKS = {'ps1', 'saturn', 'segaCD', 'dreamcast', 'neoGeoCD'}
TRACK_LIMIT = 1 << 30


def games(path):
    """Each `game ( ... )` block of a clrmamepro list, as a dict of its fields and a list of its roms."""
    if not os.path.isfile(path):
        return
    text = open(path, encoding='utf-8', errors='replace').read()
    for block in re.finditer(r'(?ms)^game \((.*?)^\)', text):
        body = block.group(1)
        fields, roms = {}, []
        for rom in re.finditer(r'rom \((.*?)\)\s*$', body, re.M | re.S):
            roms.append({k: a or b for k, a, b in re.findall(r'(\w+) (?:"([^"]*)"|(\S+))', rom.group(1))})
        outside = re.sub(r'rom \(.*?\)\s*$', '', body, flags=re.M | re.S)
        for key, quoted, bare in re.findall(r'(?m)^\s*(\w+) (?:"([^"]*)"|(\S+))\s*$', outside):
            fields.setdefault(key, quoted or bare)
        yield fields, roms


def serial_keys(text):
    """A list's serial field, which may name several ("SLUS-00594, SLUS-00594GH"), as keys."""
    keys = []
    for part in re.split(r'[,/]', text or ''):
        key = re.sub(r'[^A-Za-z0-9]', '', part).upper()
        if key:
            keys.append('s' + key)
    return keys


def year_of(text):
    match = re.match(r'\s*(\d{4})', text or '')
    return match.group(1) if match and 1970 <= int(match.group(1)) <= 2100 else ''


def players_of(text):
    numbers = [int(n) for n in re.findall(r'\d+', text or '')]
    best = max(numbers) if numbers else 0
    return str(best) if 1 <= best <= 64 else ''


def clean(text):
    return re.sub(r'[\t\r\n]+', ' ', text or '').strip()


class Facts:
    """Year, genre and players, by key, filled from several lists; the first value found stays."""
    def __init__(self):
        self.by = {}

    def add(self, keys, year='', genre='', players=''):
        for key in keys:
            have = self.by.setdefault(key, ['', '', ''])
            for i, value in enumerate((year, clean(genre), players)):
                if value and not have[i]:
                    have[i] = value

    def of(self, keys):
        out = ['', '', '']
        for key in keys:
            for i, value in enumerate(self.by.get(key, ())):
                if value and not out[i]:
                    out[i] = value
        return out


def cartridges(db, lists):
    facts = Facts()
    for name in lists:
        for fact in ('releaseyear', 'genre', 'maxusers'):
            # The genre list spells one console another way ("Magnavox - Odyssey 2").
            for spelled in {name, name.replace('Odyssey2', 'Odyssey 2')}:
                for fields, roms in games(os.path.join(db, 'metadat', fact, spelled + '.dat')):
                    keys = ['c' + r['crc'].upper() for r in roms if r.get('crc')]
                    facts.add(keys, year_of(fields.get('releaseyear')), fields.get('genre', ''), players_of(fields.get('users')))
    lines = []
    for name in lists:
        for fields, roms in games(os.path.join(db, 'metadat', 'no-intro', name + '.dat')):
            keys = sorted({'c' + r['crc'].upper() for r in roms if len(r.get('crc', '')) == 8})
            if keys and fields.get('name'):
                lines.append((clean(fields['name']), *facts.of(keys), ' '.join(keys)))
    return lines


def nintendo_code(serial):
    """The four characters Redump's GameCube and Wii serials ("DL-DOL-GW7E-USA") share with the disc's own six."""
    match = re.search(r'(?:DOL|RVL)-([A-Z0-9]{4})(?:-|$)', serial or '')
    return match.group(1) if match else None


def discs(db, redump, fact_lists, system):
    facts = Facts()
    gametdb = []
    for path in fact_lists:
        for fields, roms in games(os.path.join(db, path)):
            keys = serial_keys(fields.get('serial'))
            facts.add(keys, year_of(fields.get('releaseyear')), fields.get('genre', ''), players_of(fields.get('users')))
            if path.startswith('dat/') and fields.get('name') and keys:
                gametdb.append((fields['name'], keys))
    lines = []
    named = {}
    for fields, roms in games(os.path.join(db, 'metadat', 'redump', redump + '.dat')):
        name = clean(fields.get('name'))
        if not name:
            continue
        keys = [] if system in ('gamecube', 'wii') else serial_keys(fields.get('serial'))
        first = roms[0] if roms else {}
        if system in TRACKS and len(first.get('crc', '')) == 8 and int(first.get('size', '0') or 0) <= TRACK_LIMIT:
            keys.append('c' + first['crc'].upper())
        code = nintendo_code(fields.get('serial'))
        if code:
            named.setdefault(code, name)
        keys = sorted(set(keys))
        if keys:
            lines.append((name, *facts.of(keys), ' '.join(keys)))
    # GameCube and Wii discs carry a six-character code, which the GameTDB lists have: named as Redump names them
    # when Redump has the disc, so that covers are found under the same name.
    for name, keys in gametdb:
        six = [k for k in keys if len(k) == 7]
        if not six:
            continue
        lines.append((clean(named.get(six[0][1:5], name)), *facts.of(six), ' '.join(sorted(six))))
    return lines


def main():
    db, out = sys.argv[1], sys.argv[2]
    os.makedirs(out, exist_ok=True)
    total = 0
    for system, lists in CARTRIDGES.items():
        total += write(out, system, cartridges(db, lists))
    for system, (redump, fact_lists) in DISCS.items():
        total += write(out, system, discs(db, redump, fact_lists, system))
    print(f'{total} games in {out}')
    if total < 50000:
        sys.exit('fewer games than expected: has the database moved its files?')


def write(out, system, lines):
    seen = set()
    kept = [line for line in lines if not (line in seen or seen.add(line))]
    with open(os.path.join(out, system + '.tsv'), 'w', encoding='utf-8', newline='\n') as file:
        for line in kept:
            file.write('\t'.join(line) + '\n')
    print(f'{system}: {len(kept)}')
    return len(kept)


if __name__ == '__main__':
    main()
