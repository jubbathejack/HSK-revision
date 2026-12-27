#!/usr/bin/env python3
"""
Generates opaque raster PNG app icons (180x180, 192x192, 512x512) matching
src/main/resources/static/icon.svg using the bundled LXGW WenKai GB WOFF2 font.
"""

from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

REPO_ROOT = Path(__file__).resolve().parent.parent
STATIC_DIR = REPO_ROOT / "src" / "main" / "resources" / "static"
FONT_PATH = STATIC_DIR / "fonts" / "LXGWWenKaiGB-Regular.woff2"

BG_COLOR = (180, 43, 35, 255)       # #b42b23
BORDER_COLOR = (247, 245, 240, 102) # #f7f5f0 at 40% opacity
GLYPH_COLOR = (255, 253, 249, 255)  # #fffdf9
GLYPH = "汉"
SUPERSAMPLE_SCALE = 4

OUTPUT_ICONS = (
    ("apple-touch-icon.png", 180),
    ("icon-192.png", 192),
    ("icon-512.png", 512),
)


def render_icon(size: int) -> Image.Image:
    """Renders a full-bleed opaque RGB seal icon at the given square size."""
    canvas = size * SUPERSAMPLE_SCALE
    image = Image.new("RGBA", (canvas, canvas), BG_COLOR)

    # Composite subtle inner rounded-rectangle border matching icon.svg
    inset = round(canvas * 10 / 128)
    radius = round(canvas * 18 / 128)
    stroke_width = max(1, round(canvas * 3 / 128))
    overlay = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    overlay_draw = ImageDraw.Draw(overlay)
    overlay_draw.rounded_rectangle(
        (inset, inset, canvas - inset - 1, canvas - inset - 1),
        radius=radius,
        outline=BORDER_COLOR,
        width=stroke_width,
    )
    image = Image.alpha_composite(image, overlay)

    # Render optically centered Hanzi glyph using bundled LXGW WenKai GB font
    font_size = round(canvas * 68 / 128)
    font = ImageFont.truetype(str(FONT_PATH), font_size)
    draw = ImageDraw.Draw(image)
    bbox = draw.textbbox((0, 0), GLYPH, font=font)
    text_w = bbox[2] - bbox[0]
    text_h = bbox[3] - bbox[1]
    x = (canvas - text_w) / 2 - bbox[0]
    y = (canvas - text_h) / 2 - bbox[1]
    draw.text((x, y), GLYPH, font=font, fill=GLYPH_COLOR)

    # Drop alpha channel so iOS applies its squircle mask cleanly without black corners
    rgb_image = image.convert("RGB")
    return rgb_image.resize((size, size), Image.Resampling.LANCZOS)


def main() -> None:
    if not FONT_PATH.is_file():
        raise FileNotFoundError(f"Bundled font not found: {FONT_PATH}")

    for filename, size in OUTPUT_ICONS:
        out_path = STATIC_DIR / filename
        icon = render_icon(size)
        icon.save(out_path, format="PNG", optimize=True)
        print(f"Wrote {out_path} ({icon.size[0]}x{icon.size[1]}, mode={icon.mode}, {out_path.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
