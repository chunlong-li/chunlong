#!/usr/bin/env python3
"""生成「春龙开源」的图标：印章龙（金框 + 龙字，深棕底）。

    python3 tools/make-icon.py

两种形态：
  - 传统图标 mipmap-*/ic_launcher.png：深棕渐变底 + 圆角方框 + 龙（框贴边，老系统直接用）
  - 自适应图标 mipmap-*/ic_launcher_fg.png：只有金框 + 龙，方框缩到圆形安全区内
    （Android 8+ 会按系统形状裁切，框贴边的话四角会被切掉）
背景渐变在 res/drawable/ic_launcher_bg.xml。
"""
import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(HERE, "app/src/main/res")

CJK = "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf"
GOLD = (214, 150, 86, 255)          # 印章边框
GOLD_TEXT = (226, 186, 132, 255)    # 龙字
BG_TOP = (52, 39, 27)
BG_BOTTOM = (24, 18, 13)

DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}
SS = 4


def gradient(size, top, bottom):
    w, h = size
    img = Image.new("RGB", size)
    d = ImageDraw.Draw(img)
    for y in range(h):
        t = y / max(1, h - 1)
        d.line([(0, y), (w, y)], fill=tuple(int(top[i] + (bottom[i] - top[i]) * t) for i in range(3)))
    return img.convert("RGBA")


def draw_dragon(d, S, center, color, frac):
    f = ImageFont.truetype(CJK, int(S * frac))
    bb = d.textbbox((0, 0), "龙", font=f)
    tw, th = bb[2] - bb[0], bb[3] - bb[1]
    d.text((center[0] - tw / 2 - bb[0], center[1] - th / 2 - bb[1]), "龙", font=f, fill=color)


def seal(size, legacy=True):
    """legacy=True：传统方形图标（圆角底）；False：自适应前景（透明底，框更小）"""
    S = size * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    if legacy:
        bg = gradient((S, S), BG_TOP, BG_BOTTOM)
        mask = Image.new("L", (S, S), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.22), fill=255)
        img.paste(bg, (0, 0), mask)
        inset, radius, stroke, frac = 0.115, 0.13, 0.022, 0.50
    else:
        # 缩到圆形安全区（直径 66/108）以内，四角才不会被裁掉
        inset, radius, stroke, frac = 0.20, 0.13, 0.024, 0.42

    d = ImageDraw.Draw(img)
    d.rounded_rectangle(
        [S * inset, S * inset, S * (1 - inset), S * (1 - inset)],
        radius=S * radius, outline=GOLD, width=max(2, int(S * stroke))
    )
    draw_dragon(d, S, (S / 2, S / 2 + S * 0.012), GOLD_TEXT, frac)
    return img.resize((size, size), Image.LANCZOS)


def main():
    for dens, factor in DENSITIES.items():
        folder = os.path.join(RES, "mipmap-" + dens)
        os.makedirs(folder, exist_ok=True)
        seal(int(48 * factor), legacy=True).save(os.path.join(folder, "ic_launcher.png"))
        seal(int(108 * factor), legacy=False).save(os.path.join(folder, "ic_launcher_fg.png"))
        print("ok", folder)

    anydpi = os.path.join(RES, "mipmap-anydpi-v26")
    os.makedirs(anydpi, exist_ok=True)
    with open(os.path.join(anydpi, "ic_launcher.xml"), "w") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_bg" />
    <foreground android:drawable="@mipmap/ic_launcher_fg" />
</adaptive-icon>
""")
    with open(os.path.join(RES, "drawable/ic_launcher_bg.xml"), "w") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient
        android:angle="270"
        android:startColor="#34271B"
        android:endColor="#18120D" />
</shape>
""")
    print("ok", anydpi, "+ ic_launcher_bg.xml")


if __name__ == "__main__":
    main()
