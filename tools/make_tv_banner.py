# The Android TV launcher's banner (app/src/main/res/drawable-xhdpi/banner.png, 320x180): Kestrel's own icon and name.
# Usage: python tools/make_tv_banner.py app/src/main/res/ app/src/main/res/drawable-xhdpi/banner.png
import sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter
d=sys.argv[1]; out=sys.argv[2]
W,H=640,360
bg=Image.new('RGB',(W,H),(11,22,43))
glow=Image.new('L',(W,H),0); g=ImageDraw.Draw(glow); g.ellipse((-60,-40,420,400),fill=150)
glow=glow.filter(ImageFilter.GaussianBlur(70))
bg=Image.composite(Image.new('RGB',(W,H),(26,74,98)),bg,glow)
mark=Image.open(d+'drawable-nodpi/kestrel_mark.webp').convert('RGBA').resize((272,272),Image.LANCZOS)
bg.paste(mark,(36,44),mark)
dr=ImageDraw.Draw(bg)
def font(size):
    f=ImageFont.truetype(d+'font/nunito.ttf',size)
    try: f.set_variation_by_axes([900])
    except Exception: pass
    return f
dr.text((332,104),"Kestrel",font=font(74),fill=(255,255,255))
dr.text((334,180),"Lab",font=font(74),fill=(240,138,58))
bg.resize((320,180),Image.LANCZOS).save(out,'PNG',optimize=True)
