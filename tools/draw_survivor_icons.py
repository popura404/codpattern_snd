"""Rebuild the native pixel art for the players-remaining HUD."""
from pathlib import Path
from PIL import Image, ImageDraw

# A head and shoulders are enough to count players at a glance.
PERSON = (
    "    ##    ",
    "   ####   ",
    "   ####   ",
    "    ##    ",
    "          ",
    "          ",
    "   ####   ",
    " ######## ",
    "##########",
    "##########",
)
C4 = (
    " ####    ## ",
    "##      ### ",
    "##     # ## ",
    "##    #  ## ",
    "##    ##### ",
    "##       ## ",
    " ####    ## ",
)

atlas = Image.new("RGBA", (80, 16))
for slot, (shape, color, edge) in enumerate((
        (PERSON, "#eb696b", "#47232a"), (PERSON, "#66a9ef", "#20394f"),
        (PERSON, "#e5e8eb", "#484b52"), (C4, "#c0c7cd", "#353c44"), (C4, "#f3ad5d", "#573b27"))):
    x0 = slot * 16 + (16 - len(shape[0])) // 2
    y0 = (16 - len(shape)) // 2
    points = [(x0 + x, y0 + y) for y, row in enumerate(shape) for x, c in enumerate(row) if c == "#"]
    draw = ImageDraw.Draw(atlas)
    # A fine edge keeps the flat silhouettes and unboxed letters readable against bright sky.
    for dx, dy in ((0, -1), (0, 1), (-1, 0), (1, 0)):
        draw.point([(x + dx, y + dy) for x, y in points], fill=edge)
    draw.point(points, fill=color)

target = Path(__file__).resolve().parents[1] / "src/main/resources/assets/codpattern_snd/textures/gui/survivors.png"
target.parent.mkdir(parents=True, exist_ok=True)
atlas.save(target)
