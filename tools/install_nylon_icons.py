#!/usr/bin/env python3
"""Install generated Nylon assets (assets-src/nylon/) into res/.

- 8 time-of-day icons: adaptive-icon XML (coloured background +
  foreground PNG) + legacy square/round mipmaps at every density.
- Pet / skate images -> res/drawable-nodpi/nylon_*.png (max 640px).
Run after tools/make_nylon_assets.py.
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "assets-src", "nylon")
RES = os.path.join(ROOT, "res")

PERIODS = [
    ("sleepy",   (124, 92, 181)),   # dawn purple
    ("reading",  (91, 52, 143)),
    ("eating",   (138, 91, 166)),
    ("laptop",   (85, 38, 127)),
    ("fun",      (122, 63, 160)),
    ("library",  (62, 42, 107)),
    ("bedtime",  (46, 21, 71)),
    ("allnight", (30, 16, 56)),
]
DENSITIES = [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
             ("xxhdpi", 144), ("xxxhdpi", 192)]


def gradient_bg(size, top, bottom, round_mask=False):
    img = Image.new("RGBA", (size, size), top + (255,))
    d = ImageDraw.Draw(img)
    for y in range(size):
        f = y / max(1, size - 1)
        c = tuple(round(top[i] + (bottom[i] - top[i]) * f) for i in range(3))
        d.line([(0, y), (size, y)], fill=c + (255,))
    if round_mask:
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size - 1, size - 1], fill=255)
        out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        out.paste(img, (0, 0), mask)
        return out
    return img


def darker(c, f=0.62):
    return tuple(round(v * f) for v in c)


def main():
    os.makedirs(os.path.join(RES, "drawable-nodpi"), exist_ok=True)
    os.makedirs(os.path.join(RES, "mipmap-anydpi-v26"), exist_ok=True)
    os.makedirs(os.path.join(RES, "drawable"), exist_ok=True)

    for name, bg in PERIODS:
        src = Image.open(os.path.join(SRC, f"icon_{name}.png")).convert("RGBA")
        # Adaptive foreground (432px = 108dp @ xxxhdpi).
        fg = src.resize((432, 432), Image.LANCZOS)
        fg.save(os.path.join(RES, "drawable-nodpi", f"nylon_icon_{name}_fg.png"))
        # Background gradient drawable.
        top = "#%02X%02X%02X" % bg
        bot = "#%02X%02X%02X" % darker(bg)
        with open(os.path.join(RES, "drawable",
                               f"ic_nylon_{name}_background.xml"), "w") as f:
            f.write(f'''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp" android:height="108dp"
    android:viewportWidth="108" android:viewportHeight="108">
    <path android:pathData="M0,0 h108 v108 h-108 z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear"
                android:startX="54" android:startY="0"
                android:endX="54" android:endY="108">
                <item android:offset="0" android:color="{top}"/>
                <item android:offset="1" android:color="{bot}"/>
            </gradient>
        </aapt:attr>
    </path>
</vector>
''')
        for suffix in ("", "_round"):
            with open(os.path.join(RES, "mipmap-anydpi-v26",
                                   f"ic_nylon_{name}{suffix}.xml"), "w") as f:
                f.write(f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_nylon_{name}_background"/>
    <foreground android:drawable="@drawable/nylon_icon_{name}_fg"/>
</adaptive-icon>
''')
        # Legacy mipmaps.
        for dens, size in DENSITIES:
            out_dir = os.path.join(RES, f"mipmap-{dens}")
            os.makedirs(out_dir, exist_ok=True)
            for suffix, rnd in (("", False), ("_round", True)):
                canvas = gradient_bg(size, bg, darker(bg), rnd)
                inset = round(size * 0.10)
                fg_s = src.resize((size - inset * 2, size - inset * 2),
                                  Image.LANCZOS)
                canvas.alpha_composite(fg_s, (inset, inset))
                canvas.save(os.path.join(out_dir, f"ic_nylon_{name}{suffix}.png"))

    # Pet + skate.
    for name in ("pet_idle", "pet_happy", "pet_laptop",
                 "pet_homework", "pet_skate"):
        img = Image.open(os.path.join(SRC, f"{name}.png")).convert("RGBA")
        img.thumbnail((640, 640), Image.LANCZOS)
        img.save(os.path.join(RES, "drawable-nodpi", f"nylon_{name}.png"))
        print(name, img.size)
    print("icons installed:", len(PERIODS))


if __name__ == "__main__":
    main()
