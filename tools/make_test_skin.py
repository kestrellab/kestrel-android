#!/usr/bin/env python3
"""Makes the self-test's controller skins: our own, drawn here, in the .deltaskin format (a zip of info.json and the
pictures it names). No one else's skin is used. Usage: tools/make_test_skin.py <folder>

  test-gba.deltaskin   Game Boy Advance: upright and sideways, edge-to-edge and standard (PNG upright, PDF sideways),
                       an iPad layout upright, an A+B item, hold and toggle fast forward, quick save and load, menu,
                       a d-pad, a thumb stick with its own cap, and extended edges.
  test-ds.deltaskin    DS: upright only, its two screens placed apart, so sideways falls back to Kestrel's own buttons.
  test-gba.manicskin   The GBA skin under Manic's ending: the same kind of zip, so it is read.
  bad.manicskin        A zip without an info.json: refused as not supported.
  broken.deltaskin     Not a zip at all: refused.
  noinfo.deltaskin     A zip with a picture and no info.json: refused.
"""
import io, json, os, struct, sys, zipfile, zlib

BACK = (40, 44, 56, 255)
COLOURS = {"a": (214, 64, 70, 255), "b": (230, 170, 40, 255), "ab": (240, 120, 60, 255), "dpad": (90, 96, 110, 255),
           "l": (120, 126, 140, 255), "r": (120, 126, 140, 255), "start": (150, 150, 160, 255), "select": (150, 150, 160, 255),
           "menu": (110, 90, 210, 255), "quickSave": (60, 160, 120, 255), "quickLoad": (60, 130, 170, 255),
           "fastForward": (200, 90, 160, 255), "toggleFastForward": (160, 90, 200, 255), "stick": (70, 74, 86, 255)}


def png(width, height, rects, hole=None):
    """A picture: the background, a clear hole where the game's picture shows, and a filled box for each rect."""
    rows = []
    for y in range(height):
        row = bytearray()
        for x in range(width):
            pixel = BACK
            if hole and any(h[0] <= x < h[0] + h[2] and h[1] <= y < h[1] + h[3] for h in hole):
                pixel = (0, 0, 0, 0)
            for (rx, ry, rw, rh, colour) in rects:
                if rx <= x < rx + rw and ry <= y < ry + rh:
                    pixel = colour
            row += bytes(pixel)
        rows.append(b"\0" + bytes(row))
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(b"".join(rows), 9)) + chunk(b"IEND", b""))


def pdf(width, height, rects, hole):
    """A one-page PDF the size of the mapping: the background round the hole, and the rects, in PDF's upward units."""
    ops = []
    def fill(x, y, w, h, colour):
        r, g, b = (c / 255 for c in colour[:3])
        ops.append(f"{r:.3f} {g:.3f} {b:.3f} rg {x} {height - y - h} {w} {h} re f")
    hx, hy, hw, hh = hole
    fill(0, 0, width, hy, BACK)
    fill(0, hy + hh, width, height - hy - hh, BACK)
    fill(0, hy, hx, hh, BACK)
    fill(hx + hw, hy, width - hx - hw, hh, BACK)
    for (x, y, w, h, colour) in rects:
        fill(x, y, w, h, colour)
    content = "\n".join(ops).encode()
    objects = [b"<< /Type /Catalog /Pages 2 0 R >>", b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
               f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {width} {height}] /Contents 4 0 R /Resources << >> >>".encode(),
               b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream"]
    out = io.BytesIO()
    out.write(b"%PDF-1.4\n")
    offsets = []
    for number, body in enumerate(objects, 1):
        offsets.append(out.tell())
        out.write(f"{number} 0 obj\n".encode() + body + b"\nendobj\n")
    xref = out.tell()
    out.write(f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode())
    for offset in offsets:
        out.write(f"{offset:010d} 00000 n \n".encode())
    out.write(f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode())
    return out.getvalue()


def frame(x, y, w, h):
    return {"x": x, "y": y, "width": w, "height": h}


def item(kind, inputs, x, y, w, h, **extra):
    return dict({"inputs": inputs, "frame": frame(x, y, w, h)}, **extra), (x, y, w, h, COLOURS[kind])


DPAD = {"up": "up", "down": "down", "left": "left", "right": "right"}
STICK = {"up": "analogStickUp", "down": "analogStickDown", "left": "analogStickLeft", "right": "analogStickRight"}


def gba_upright(w, h):
    """An upright layout of `w` by `h`: the screen at the top, the buttons below, everything placed in shares."""
    def at(x, y, bw, bh):
        return round(x * w), round(y * h), round(bw * w), round(bh * h)
    parts = [
        item("dpad", DPAD, *at(0.06, 0.56, 0.36, 0.17)),
        item("a", ["a"], *at(0.72, 0.56, 0.2, 0.09), extendedEdges={"right": 12}),
        item("b", ["b"], *at(0.52, 0.66, 0.2, 0.09)),
        item("ab", ["a", "b"], *at(0.68, 0.64, 0.08, 0.04)),
        item("l", ["l"], *at(0.04, 0.38, 0.24, 0.045)),
        item("r", ["r"], *at(0.72, 0.38, 0.24, 0.045)),
        item("fastForward", ["fastForward"], *at(0.04, 0.45, 0.2, 0.045)),
        item("toggleFastForward", ["toggleFastForward"], *at(0.76, 0.45, 0.2, 0.045)),
        item("select", ["select"], *at(0.28, 0.82, 0.17, 0.035)),
        item("start", ["start"], *at(0.55, 0.82, 0.17, 0.035)),
        item("quickSave", ["quickSave"], *at(0.04, 0.9, 0.2, 0.04)),
        item("menu", ["menu"], *at(0.4, 0.9, 0.2, 0.04)),
        item("quickLoad", ["quickLoad"], *at(0.76, 0.9, 0.2, 0.04)),
    ]
    screen = at(0.065, 0.07, 0.87, 0.29)
    return parts, screen


def gba_skin():
    files, reps = {}, {"iphone": {}, "ipad": {}}
    for display, (w, h) in {"edgeToEdge": (414, 896), "standard": (375, 667)}.items():
        parts, screen = gba_upright(w, h)
        name = f"upright-{display}.png"
        files[name] = png(w, h, [p[1] for p in parts], [screen])
        reps["iphone"][display] = {"portrait": {
            "assets": {"medium": name}, "mappingSize": {"width": w, "height": h}, "gameScreenFrame": frame(*screen),
            "extendedEdges": {"top": 6, "bottom": 6, "left": 6, "right": 6}, "items": [p[0] for p in parts]}}
    w, h = 768, 1024
    parts, screen = gba_upright(w, h)
    files["ipad.png"] = png(w, h, [p[1] for p in parts], [screen])
    reps["ipad"]["standard"] = {"portrait": {"assets": {"large": "ipad.png"}, "mappingSize": {"width": w, "height": h},
                                             "gameScreenFrame": frame(*screen), "items": [p[0] for p in parts]}}
    # Sideways: a PDF, the screen in the middle, a thumb stick with its own cap on the left.
    w, h = 896, 414
    screen = (208, 27, 480, 320)
    stick_cap = png(40, 40, [(0, 0, 40, 40, (230, 230, 236, 255))])
    files["stick.png"] = stick_cap
    sideways = [
        item("stick", STICK, 40, 220, 120, 120, thumbstick={"name": "stick.png", "width": 50, "height": 50}),
        item("dpad", DPAD, 40, 60, 120, 120),
        item("a", ["a"], 776, 150, 80, 80),
        item("b", ["b"], 716, 240, 80, 80),
        item("ab", ["a", "b"], 760, 225, 40, 30),
        item("l", ["l"], 20, 10, 140, 36),
        item("r", ["r"], 736, 10, 140, 36),
        item("fastForward", ["fastForward"], 20, 360, 90, 40),
        item("toggleFastForward", ["toggleFastForward"], 786, 360, 90, 40),
        item("quickSave", ["quickSave"], 260, 360, 90, 40),
        item("menu", ["menu"], 403, 360, 90, 40),
        item("quickLoad", ["quickLoad"], 546, 360, 90, 40),
        item("start", ["start"], 716, 60, 70, 30),
        item("select", ["select"], 716, 100, 70, 30),
    ]
    files["sideways.pdf"] = pdf(w, h, [p[1] for p in sideways], screen)
    for display in ("edgeToEdge", "standard"):
        reps["iphone"][display]["landscape"] = {"assets": {"resizable": "sideways.pdf"}, "mappingSize": {"width": w, "height": h},
                                                "gameScreenFrame": frame(*screen), "items": [p[0] for p in sideways]}
    info = {"name": "Kestrel Test GBA", "identifier": "com.kestrellab.test.gba", "gameTypeIdentifier": "com.rileytestut.delta.game.gba",
            "debug": False, "representations": reps}
    return info, files


def ds_skin():
    w, h = 414, 896
    top, touch = (47, 40, 320, 240), (47, 300, 320, 240)
    parts = [
        item("dpad", DPAD, 30, 600, 140, 140),
        item("a", ["a"], 310, 600, 80, 80),
        item("b", ["b"], 230, 680, 80, 80),
        item("l", ["l"], 20, 555, 100, 32),
        item("r", ["r"], 294, 555, 100, 32),
        item("start", ["start"], 230, 790, 70, 30),
        item("select", ["select"], 114, 790, 70, 30),
        item("menu", ["menu"], 172, 840, 70, 30),
    ]
    files = {"ds.png": png(w, h, [p[1] for p in parts], [top, touch])}
    info = {"name": "Kestrel Test DS", "identifier": "com.kestrellab.test.ds", "gameTypeIdentifier": "com.rileytestut.delta.game.ds",
            "representations": {"iphone": {"edgeToEdge": {"portrait": {
                "assets": {"small": "ds.png"}, "mappingSize": {"width": w, "height": h},
                "screens": [{"inputFrame": frame(0, 0, 256, 192), "outputFrame": frame(*top)},
                            {"inputFrame": frame(0, 192, 256, 192), "outputFrame": frame(*touch)}],
                "items": [p[0] for p in parts]}}}}}
    return info, files


def zipped(info, files):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        if info is not None:
            z.writestr("info.json", json.dumps(info, indent=1))
        for name, data in files.items():
            z.writestr(name, data)
    return out.getvalue()


def main():
    folder = sys.argv[1]
    os.makedirs(folder, exist_ok=True)
    gba = zipped(*gba_skin())
    made = {
        "test-gba.deltaskin": gba,
        "test-ds.deltaskin": zipped(*ds_skin()),
        "test-gba.manicskin": gba,
        "bad.manicskin": zipped(None, {"skin.json": b"{}"}),
        "broken.deltaskin": b"This is not a zip, so it is not a skin.\n",
        "noinfo.deltaskin": zipped(None, {"picture.png": png(4, 4, [])}),
    }
    for name, data in made.items():
        with open(os.path.join(folder, name), "wb") as f:
            f.write(data)
    print("made", ", ".join(made))


if __name__ == "__main__":
    main()
