"""Rebuild the native pixel art for the players-remaining HUD."""
from pathlib import Path
from PIL import Image, ImageDraw

# All three states use the same symmetric silhouette, including the outline.
PERSON = (
    "    ##    ",
    "   ####   ",
    "   ####   ",
    "    ##    ",
    "          ",
    "  ######  ",
    " ######## ",
    "##########",
    "# ###### #",
    "# ###### #",
    "  ######  ",
    "  ##  ##  ",
    "  ##  ##  ",
    "  ##  ##  ",
)
atlas = Image.new("RGBA", (80, 16))
for slot, (base, edge) in enumerate((
        ("#eb696b", "#47232a"), ("#66a9ef", "#20394f"), ("#e5e8eb", "#484b52"))):
    icon = Image.new("RGBA", (16, 16))
    draw = ImageDraw.Draw(icon)
    points = [(3 + x, 1 + y) for y, row in enumerate(PERSON) for x, c in enumerate(row) if c == "#"]
    for x, y in points:
        draw.point([(x-1, y), (x+1, y), (x, y-1), (x, y+1)], fill=edge)
    draw.point(points, fill=base)
    atlas.paste(icon, (16 * slot, 0))

# The compact charge has a wire above the case and a punched-out C4 label.
for slot, (base, edge) in enumerate((("#c0c7cd", "#353c44"), ("#f3ad5d", "#573b27")), start=3):
    icon = Image.new("RGBA", (16, 16))
    draw = ImageDraw.Draw(icon)
    draw.line([(3, 6), (3, 3), (5, 1), (9, 1), (10, 2), (10, 5)], fill=edge, width=2)
    draw.line([(3, 5), (3, 3), (5, 2), (9, 2)], fill=base)
    draw.rectangle((0, 4, 15, 13), fill=edge)
    draw.rectangle((1, 5, 14, 12), fill=base)
    for y, row in enumerate(("### # #", "#   # #", "#   ###", "#     #", "###   #")):
        draw.point([(4 + x, 6 + y) for x, c in enumerate(row) if c == "#"], fill=edge)
    atlas.paste(icon, (16 * slot, 0))

target = Path(__file__).resolve().parents[1] / "src/main/resources/assets/codpattern_snd/textures/gui/survivors.png"
target.parent.mkdir(parents=True, exist_ok=True)
atlas.save(target)
