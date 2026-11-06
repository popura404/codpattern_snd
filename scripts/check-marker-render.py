"""Check paired real-client screenshots of S&D world markers; needs Pillow."""
import json
import sys
from pathlib import Path

from PIL import Image, ImageChops

run = Path(sys.argv[1])
assert (run / "capture-result.txt").read_text().startswith("Captured 13"), "Marker scenes were not captured"
photos = {p.stem: Image.open(p).convert("RGB") for p in (run / "screenshots").glob("*.png")}
width, height = photos["empty"].size
left_site = (.16, .12, .40, .39)
right_site = (.61, .12, .84, .39)
# The fixture projects far objectives below the crosshair and the tracked carrier above it.
# Keep the vanilla attack-strength indicator immediately below the crosshair out of those crops.
far_bomb = (.42, .545, .58, .635)
tracked_bomb = (.42, .42, .58, .49)
overhead = (.4, .43, .6, .55)
counts = {}


def compare(a, b, region, visible):
    box = tuple(round(n * (width if i % 2 == 0 else height)) for i, n in enumerate(region))
    channels = ImageChops.difference(photos[a].crop(box), photos[b].crop(box)).split()
    difference = ImageChops.lighter(ImageChops.lighter(channels[0], channels[1]), channels[2])
    count = sum(difference.histogram()[40:])
    counts[f"{a} vs {b} {box}"] = count
    assert count >= 25 if visible else count < 12, (a, b, box, count)


for site in (left_site, right_site):
    compare("attack-sites", "empty", site, True)
    compare("defend-sites", "empty", site, True)
    compare("attack-sites", "defend-sites", site, True)
compare("attack-ground", "attack-sites", far_bomb, True)
compare("attack-far-carrier", "attack-sites", far_bomb, True)
compare("attack-far-carrier", "attack-ground", far_bomb, True)
compare("attack-tracked-carrier", "attack-sites", tracked_bomb, True)
compare("attack-tracked-carrier", "attack-sites", far_bomb, False)
for state in ("defend-unplanted", "defend-ground-injected", "defend-carried-injected"):
    compare(state, "defend-sites", far_bomb, False)
compare("own-carrier", "own-empty", overhead, False)
compare("follow-carrier", "follow-empty", overhead, False)
print(json.dumps({"viewport": [width, height], "changedPixels": counts}, indent=2))
