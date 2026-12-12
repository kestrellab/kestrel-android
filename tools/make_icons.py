"""Makes the Android icons and the mark from the iPhone app's own pictures.
Usage: python tools/make_icons.py <iPhone repo>/Texel/Resources/Assets.xcassets"""
import os
import sys

from PIL import Image, ImageFilter

source = sys.argv[1]
res = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res")
names = {"kestrel": "KestrelLab", "neon": "KestrelLabNeon", "dusk": "KestrelLabDusk", "daybreak": "KestrelLabDaybreak", "crimson": "KestrelLabCrimson",
         "sakura": "KestrelLabSakura", "emerald": "KestrelLabEmerald", "arctic": "KestrelLabArctic", "onyx": "KestrelLabOnyx"}

ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/icon_{0}_back" />
    <foreground android:drawable="@drawable/icon_{0}_front" />
</adaptive-icon>
"""


def save(image, folder, name, **options):
    os.makedirs(os.path.join(res, folder), exist_ok=True)
    image.save(os.path.join(res, folder, name), **options)


for name, asset in names.items():
    art = Image.open(os.path.join(source, asset + ".appiconset", "AppIcon.png")).convert("RGB")
    save(art.resize((256, 256), Image.LANCZOS), "drawable-nodpi", f"icon_{name}.webp", quality=88)
    # Android shows the middle 72 of an icon's 108 units, cut to the maker's shape. The whole picture goes there, and
    # its own colours carry on past its edges for the parts that show while the icon moves.
    size, inner = 432, 300
    back = art.resize((size, size), Image.LANCZOS).filter(ImageFilter.GaussianBlur(26))
    save(back, "drawable-nodpi", f"icon_{name}_back.webp", quality=80)
    front = Image.new("RGBA", (size, size))
    picture = art.resize((inner, inner), Image.LANCZOS).convert("RGBA")
    mask = Image.new("L", (inner, inner), 0)
    mask.paste(255, (8, 8, inner - 8, inner - 8))
    picture.putalpha(mask.filter(ImageFilter.GaussianBlur(4)))
    front.paste(picture, ((size - inner) // 2,) * 2)
    save(front, "drawable-nodpi", f"icon_{name}_front.webp", quality=90)
    os.makedirs(os.path.join(res, "mipmap-anydpi"), exist_ok=True)
    with open(os.path.join(res, "mipmap-anydpi", "icon.xml" if name == "kestrel" else f"icon_{name}.xml"), "w", newline="\n") as f:
        f.write(ADAPTIVE.format(name))

mark = Image.open(os.path.join(source, "KestrelMark.imageset", "KestrelMark.png")).convert("RGBA")
save(mark.resize((384, 384), Image.LANCZOS), "drawable-nodpi", "kestrel_mark.webp", quality=92)
