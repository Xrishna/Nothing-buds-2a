#!/usr/bin/env python3
"""
Procedural decal and PBR grain texture generator for the CMF Buds 2a (B185)
Dark Grey 3D model. Outputs crisp lightweight PNGs into tools/textures/.
"""

import os
import random
from PIL import Image, ImageDraw, ImageFont

OUT = os.path.join(os.path.dirname(__file__), "textures")
os.makedirs(OUT, exist_ok=True)


def draw_dot_glyph(draw, x0, y0, rows, dot_r, pitch, color):
    for r, row in enumerate(rows):
        for c, ch in enumerate(row):
            if ch == "#":
                cx = x0 + c * pitch
                cy = y0 + r * pitch
                draw.ellipse((cx - dot_r, cy - dot_r, cx + dot_r, cy + dot_r), fill=color)


def make_cmf_lid_logo():
    """Dot-matrix 'cmf' + 'by NOTHING' matching b185_black_case.png & IMG_20261227_203603.jpg."""
    w, h = 512, 256
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # Approximate CMF dot-matrix geometric glyphs
    glyph_c = [
        " ####",
        "##   ",
        "#    ",
        "##   ",
        " ####",
    ]
    glyph_m = [
        "### ###",
        "# ## #",
        "# ## #",
        "#    #",
        "#    #",
    ]
    glyph_f = [
        "  ###",
        " #   ",
        "#### ",
        " #   ",
        " #   ",
    ]
    # Refine 'm' and 'f' to match the iconic rounded dot-matrix CMF mark
    glyph_c = [
        " #### ",
        "#    #",
        "#     ",
        "#    #",
        " #### ",
    ]
    glyph_m = [
        "# ## # ",
        "## ## #",
        "#  #  #",
        "#  #  #",
        "#  #  #",
    ]
    glyph_f = [
        "   ##",
        " ####",
        " #   ",
        "###  ",
        " #   ",
    ]
    # Cleaner 7-row dot grid for ultra crisp 'cmf'
    c_rows = [
        " ##### ",
        "##   ##",
        "#      ",
        "#      ",
        "##   ##",
        " ##### ",
    ]
    m_rows = [
        "## # ##",
        "### ###",
        "# ### #",
        "#  #  #",
        "#  #  #",
        "#  #  #",
    ]
    f_rows = [
        "   ####",
        "  ##   ",
        " ####  ",
        "  ##   ",
        "  ##   ",
        "  ##   ",
    ]
    pitch = 16
    dot_r = 6
    ink = (156, 160, 168, 240)
    # CMF logo sits upper row
    y0 = 48
    x = 64
    draw_dot_glyph(d, x, y0, c_rows, dot_r, pitch, ink)
    x += 8 * pitch
    draw_dot_glyph(d, x, y0, m_rows, dot_r, pitch, ink)
    x += 8 * pitch
    draw_dot_glyph(d, x, y0, f_rows, dot_r, pitch, ink)

    # 'by NOTHING' small dot-like sans underneath
    try:
        font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf", 40)
    except Exception:
        font = ImageFont.load_default()
    d.text((64, 160), "by NOTHING", font=font, fill=(138, 142, 150, 225))
    img.save(os.path.join(OUT, "cmf_lid_logo.png"))


def make_buds_2a_interior():
    """Diagonal dot-matrix 'BUDS 2A' decal matching IMG_20261227_203711.jpg & Myntra studio photo."""
    w, h = 512, 128
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    font_5x7 = {
        "B": ["#### ", "#   #", "#   #", "#### ", "#   #", "#   #", "#### "],
        "U": ["#   #", "#   #", "#   #", "#   #", "#   #", "#   #", " ### "],
        "D": ["#### ", "#   #", "#   #", "#   #", "#   #", "#   #", "#### "],
        "S": [" ####", "#    ", "#    ", " ### ", "    #", "    #", "#### "],
        " ": ["  ", "  ", "  ", "  ", "  ", "  ", "  "],
        "2": [" ### ", "#   #", "    #", "  ## ", " #   ", "#    ", "#####"],
        "A": [" ### ", "#   #", "#   #", "#####", "#   #", "#   #", "#   #"],
    }
    pitch = 10
    dot_r = 3.8
    ink = (158, 163, 170, 240)
    x = 30
    y = 28
    for ch in "BUDS 2A":
        rows = font_5x7[ch]
        draw_dot_glyph(d, x, y, rows, dot_r, pitch, ink)
        x += (len(rows[0]) + 1.5) * pitch
    img.save(os.path.join(OUT, "buds_2a_interior.png"))


def make_lid_regulatory():
    """Subtle dark-grey regulatory print for inside the lid (matching IMG_20261227_203711.jpg)."""
    w, h = 512, 256
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    ink = (128, 132, 140, 155)
    try:
        font_sm = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 20)
        font_lg = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 34)
    except Exception:
        font_sm = ImageFont.load_default()
        font_lg = font_sm
    d.text((28, 22), "CMF Buds 2a  Model: B185", font=font_sm, fill=ink)
    d.text((28, 52), "Input: 5V = 0.5A   Output: 5V = 0.2A", font=font_sm, fill=ink)
    d.text((28, 96), "K   ♻   △   CE   EAC", font=font_lg, fill=ink)
    d.rectangle((210, 152, 268, 212), outline=ink, width=3)
    d.text((223, 162), "8", font=font_lg, fill=ink)
    d.text((192, 218), "IS 16046 / R-41234", font=font_sm, fill=ink)
    img.save(os.path.join(OUT, "lid_regulatory.png"))


def make_matte_grain():
    """Tileable subtle micro-bead matte charcoal roughness/albedo variation texture (256x256)."""
    rng = random.Random(185)
    size = 256
    img = Image.new("L", (size, size))
    px = img.load()
    for y in range(size):
        for x in range(size):
            # Subtle value around 158 (roughness ~0.62) +/- 14 for bead-blasted matte feel
            v = 158 + rng.randint(-14, 14)
            px[x, y] = max(0, min(255, v))
    img.save(os.path.join(OUT, "matte_roughness.png"))


if __name__ == "__main__":
    make_cmf_lid_logo()
    make_buds_2a_interior()
    make_lid_regulatory()
    make_matte_grain()
    print("Generated textures in", OUT)
