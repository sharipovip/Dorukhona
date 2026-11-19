#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Дорухона — генератор иконки для ПК-версии (.ico) из того же рисунка,
что и у APK.

Зачем скрипт: иконка APK и иконка EXE должны совпадать. Android рисует её
вектором (XML), Windows нужен растр (.ico), поэтому рисунок описан здесь
ОДИН раз теми же числами, что в:
    app/src/main/res/drawable/ic_launcher_foreground.xml
    app/src/main/res/drawable/ic_launcher_background.xml
    app/src/main/res/mipmap/ic_launcher.xml

Если меняешь рисунок — меняй в двух местах (XML и здесь) и запускай:

    python3 tools/icon/make_ico.py

Результат: desktop/icons/dorukhona.ico и desktop/icons/dorukhona.png
"""

from pathlib import Path

from PIL import Image, ImageDraw

# --------------------------------------------------------------------------
#  Рисунок (viewport 108×108 — как в Android-векторе)
# --------------------------------------------------------------------------
VIEWPORT = 108.0
SIZE = 1024                      # размер исходного растра

CORNER_RADIUS = 18               # скругление квадрата
GRADIENT = [                     # линейный градиент (0,0) → (108,108)
    (0.00, (0x0D, 0x6E, 0x52)),
    (0.55, (0x15, 0x84, 0x63)),
    (1.00, (0x09, 0x49, 0x36)),
]
CROSS_ARM = 4                    # скругление концов креста
CROSS_V = (48, 23, 60, 85)       # вертикальная плашка: x1, y1, x2, y2
CROSS_H = (23, 48, 85, 60)       # горизонтальная плашка
HALO_CENTER = (54, 54)           # полупрозрачный круг под крестом (как в XML)
HALO_RADIUS = 40
HALO_ALPHA = 0x18                # 9 % белого
DOT_CENTER = (54, 54)            # светлая точка в центре
DOT_RADIUS = 8
DOT_COLOR = (0x34, 0xD3, 0x99, 255)
WHITE = (255, 255, 255, 255)

ICO_SIZES = [(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)]

ROOT = Path(__file__).resolve().parents[2]
OUT_DIR = ROOT / "desktop" / "icons"


def lerp(a, b, t):
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def gradient_image(size: int) -> Image.Image:
    """Диагональный градиент ровно по тем же точкам, что в XML."""
    try:
        import numpy as np
    except ImportError:                      # запасной путь без numpy
        img = Image.new("RGB", (size, size))
        draw = ImageDraw.Draw(img)
        for y in range(size):
            for x in range(size):
                t = (x + y) / (2.0 * (size - 1))
                draw.point((x, y), fill=stop_color(t))
        return img

    yy, xx = np.mgrid[0:size, 0:size]
    t = (xx + yy) / (2.0 * (size - 1))
    c0 = np.array(GRADIENT[0][1])
    c1 = np.array(GRADIENT[1][1])
    c2 = np.array(GRADIENT[2][1])
    m1 = t <= GRADIENT[1][0]
    f1 = np.clip(t / GRADIENT[1][0], 0, 1)[..., None]
    f2 = np.clip((t - GRADIENT[1][0]) / (1 - GRADIENT[1][0]), 0, 1)[..., None]
    px = np.where(m1[..., None], c0 + (c1 - c0) * f1, c1 + (c2 - c1) * f2)
    return Image.fromarray(px.astype("uint8"), "RGB")


def stop_color(t: float):
    for i in range(len(GRADIENT) - 1):
        t0, c0 = GRADIENT[i]
        t1, c1 = GRADIENT[i + 1]
        if t <= t1:
            return lerp(c0, c1, 0.0 if t1 == t0 else (t - t0) / (t1 - t0))
    return GRADIENT[-1][1]


def build_icon(size: int = SIZE) -> Image.Image:
    def s(v: float) -> int:
        return round(v / VIEWPORT * size)

    base = gradient_image(size)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, size - 1, size - 1], radius=s(CORNER_RADIUS), fill=255
    )
    icon = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    icon.paste(base, (0, 0), mask)

    # мягкий круг под крестом — тот же, что в drawable/ic_launcher_background.xml
    halo = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    hx, hy = HALO_CENTER
    ImageDraw.Draw(halo).ellipse(
        [s(hx - HALO_RADIUS), s(hy - HALO_RADIUS), s(hx + HALO_RADIUS), s(hy + HALO_RADIUS)],
        fill=(255, 255, 255, HALO_ALPHA),
    )
    halo.putalpha(Image.composite(halo.split()[3], Image.new("L", (size, size), 0), mask))
    icon = Image.alpha_composite(icon, halo)

    draw = ImageDraw.Draw(icon)
    draw.rounded_rectangle(
        [s(CROSS_V[0]), s(CROSS_V[1]), s(CROSS_V[2]), s(CROSS_V[3])],
        radius=s(CROSS_ARM), fill=WHITE,
    )
    draw.rounded_rectangle(
        [s(CROSS_H[0]), s(CROSS_H[1]), s(CROSS_H[2]), s(CROSS_H[3])],
        radius=s(CROSS_ARM), fill=WHITE,
    )
    cx, cy = DOT_CENTER
    draw.ellipse(
        [s(cx - DOT_RADIUS), s(cy - DOT_RADIUS), s(cx + DOT_RADIUS), s(cy + DOT_RADIUS)],
        fill=DOT_COLOR,
    )
    return icon


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    icon = build_icon()
    png_path = OUT_DIR / "dorukhona.png"
    ico_path = OUT_DIR / "dorukhona.ico"
    icon.save(png_path)
    icon.save(ico_path, format="ICO", sizes=ICO_SIZES)
    print(f"готово: {png_path.name} ({png_path.stat().st_size} байт), "
          f"{ico_path.name} ({ico_path.stat().st_size} байт)")


if __name__ == "__main__":
    main()
