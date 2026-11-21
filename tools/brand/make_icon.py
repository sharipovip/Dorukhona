#!/usr/bin/env python3
"""Generate Dorukhona launcher assets from the approved source artwork.

Source: brand/icon_source.jpg (the user's supplied logo).
Android and desktop launcher icons use the emblem crop so the pharmacy mark
remains legible at small sizes; the full wordmark source is kept in brand/.

Run: python3 tools/brand/make_icon.py
"""
from __future__ import annotations

from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "brand/icon_source.jpg"
# Crop the central emblem, excluding the tiny wordmark that cannot be read
# as an app launcher icon. The exact full source remains in brand/icon_source.jpg.
EMBLEM_CROP = (208, 119, 816, 727)  # square 608 x 608; excludes the wordmark


def rounded_mask(size: int, ratio: float = 0.22) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        (0, 0, size - 1, size - 1), radius=int(size * ratio), fill=255
    )
    return mask


def circle_mask(size: int) -> Image.Image:
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
    return mask


def main() -> int:
    if not SOURCE.is_file():
        raise SystemExit(f"Missing approved brand image: {SOURCE}")

    source = Image.open(SOURCE).convert("RGB")
    if source.size != (1024, 1024):
        raise SystemExit(f"Expected 1024x1024 source, got {source.size}")
    emblem = source.crop(EMBLEM_CROP).resize((1024, 1024), Image.Resampling.LANCZOS)
    rgba = emblem.convert("RGBA")

    # Older Android launcher densities.
    densities = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for density, px in densities.items():
        out = ROOT / "app/src/main/res" / f"mipmap-{density}"
        out.mkdir(parents=True, exist_ok=True)
        resized = rgba.resize((px * 4, px * 4), Image.Resampling.LANCZOS)
        square = resized.copy()
        square.putalpha(rounded_mask(px * 4))
        square.resize((px, px), Image.Resampling.LANCZOS).save(out / "ic_launcher.png")
        round_icon = resized.copy()
        round_icon.putalpha(circle_mask(px * 4))
        round_icon.resize((px, px), Image.Resampling.LANCZOS).save(out / "ic_launcher_round.png")

    # Adaptive foreground is a bitmap based on the supplied artwork. Keep the
    # crop full-bleed; Android applies its own launcher mask. Splash reuses it.
    foreground = ROOT / "app/src/main/res/drawable-nodpi"
    foreground.mkdir(parents=True, exist_ok=True)
    rgba.save(foreground / "ic_launcher_foreground.png", optimize=True)

    # Desktop artwork is updated to the same mark (Windows packaging remains deferred).
    icons = ROOT / "desktop/icons"
    icons.mkdir(parents=True, exist_ok=True)
    desktop = rgba.resize((1024, 1024), Image.Resampling.LANCZOS)
    desktop.putalpha(rounded_mask(1024))
    desktop.resize((512, 512), Image.Resampling.LANCZOS).save(icons / "dorukhona.png", optimize=True)
    desktop.save(icons / "dorukhona.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])

    # Contact-free visual preview: square, circular, and original wordmark.
    preview = Image.new("RGB", (780, 280), (245, 247, 246))
    square_preview = emblem.resize((220, 220), Image.Resampling.LANCZOS).convert("RGBA")
    square_preview.putalpha(rounded_mask(220))
    preview.paste(square_preview, (26, 30), square_preview)
    circle_preview = emblem.resize((220, 220), Image.Resampling.LANCZOS).convert("RGBA")
    circle_preview.putalpha(circle_mask(220))
    preview.paste(circle_preview, (280, 30), circle_preview)
    wordmark = source.resize((220, 220), Image.Resampling.LANCZOS)
    preview.paste(wordmark, (534, 30))
    preview.save(ROOT / "brand/icon_preview.png", optimize=True)

    print("Updated Android launcher assets, splash artwork, desktop icons, and brand preview from brand/icon_source.jpg")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
