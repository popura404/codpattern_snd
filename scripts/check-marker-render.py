"""Check paired real-client screenshots of S&D world markers; needs Pillow."""
import json
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

run = Path(sys.argv[1])
assert (run / "capture-result.txt").read_text().startswith("Captured 19 "), "Marker scenes were not captured"
photos = {p.stem: Image.open(p).convert("RGB") for p in (run / "screenshots").glob("*.png")}
width, height = photos["empty"].size
# Each site crop contains only sky around its marker, outside the round HUD.
left_site = (.25, .20, .34, .34)
right_site = (.64, .20, .73, .34)
# The fixture projects far objectives below the crosshair and the tracked carrier above it.
# Keep the vanilla attack-strength indicator immediately below the crosshair out of those crops.
far_bomb = (.42, .58, .58, .78)
tracked_bomb = (.42, .26, .58, .45)
overhead = (.4, .43, .6, .55)
counts = {}
dimensions = {}


def crop_marker(scene, region):
    box = tuple(round(n * (width if i % 2 == 0 else height)) for i, n in enumerate(region))
    foreground = photos[scene].crop(box)
    # The vignette fades in the first seconds of the run. Estimate this frame's
    # sky from the clear left and right edges to keep lighting out of comparisons.
    sky = Image.new("RGB", (2, foreground.height))
    sky.paste(foreground.crop((0, 0, 1, foreground.height)), (0, 0))
    sky.paste(foreground.crop((foreground.width - 1, 0, foreground.width, foreground.height)), (1, 0))
    return foreground, sky.resize(foreground.size, Image.Resampling.BILINEAR)


def change_mask(first, second, threshold):
    r, g, b = ImageChops.difference(first, second).split()
    difference = ImageChops.lighter(ImageChops.lighter(r, g), b)
    return difference.point(lambda v: 255 if v >= threshold else 0)


def compare(a, b, region, visible):
    a_image, a_sky = crop_marker(a, region)
    b_image, b_sky = crop_marker(b, region)
    # Halve signed (image - sky) differences to fit into unsigned channels.
    a_detail = ImageChops.subtract(a_image, a_sky, scale=2, offset=128)
    b_detail = ImageChops.subtract(b_image, b_sky, scale=2, offset=128)
    mask = change_mask(a_detail, b_detail, 16)
    count = mask.histogram()[255]
    counts[f"{a} vs {b} {region}"] = count
    assert count >= 25 if visible else count < 12, (a, b, region, count)


def square(scene, region, color):
    foreground, background = crop_marker(scene, region)
    mask = change_mask(foreground, background, 32)
    bounds = mask.getbbox()
    assert bounds, (scene, region, "missing marker")
    x1, y1, x2, y2 = bounds
    w, h = x2 - x1, y2 - y1
    dimensions[f"{scene} {region}"] = [w, h]
    # At the probe's fixed FOV, all objectives should be about 49 px on a 720p frame.
    expected = 49 * height / 720
    assert abs(w - expected) <= max(2, expected * .07), (scene, region, "expected compact marker", w, expected)
    assert abs(w - h) <= max(3, .06 * w), (scene, region, "expected square", w, h)
    assert mask.histogram()[255] >= .75 * w * h, (scene, region, "missing plate")

    # Compare to the sky at the same pixels so the sky's own blue tint cannot pass as an accent.
    colored = 0
    pixels, sky_pixels, changed = foreground.load(), background.load(), mask.load()
    for y in range(y1, y2):
        for x in range(x1, x2):
            r, _, b = pixels[x, y]
            sky_r, _, sky_b = sky_pixels[x, y]
            if changed[x, y] and (r - b > 45 if color == "red" else b - r > max(60, sky_b - sky_r + 10)):
                colored += 1
    assert colored >= w, (scene, region, f"expected {color} accent", colored)

    # Most of the interior is the backing plate. Measure how much background light
    # survives using the same plate material against two different parts of the sky.
    inset = max(2, round(w * .08))
    interior = (x1 + inset, y1 + inset, x2 - inset, y2 - inset)
    plate = ImageStat.Stat(foreground.crop(interior).convert("L")).median[0]
    sky = ImageStat.Stat(background.crop(interior).convert("L")).median[0]
    return plate, sky


for site in (left_site, right_site):
    square("attack-sites", site, "red")
    square("defend-sites", site, "blue")
    for role in ("attack", "defend"):
        compare(f"{role}-sites-swapped", f"{role}-sites", site, False)
for letter, site, unused_site in (("A", left_site, right_site), ("B", right_site, left_site)):
    for role, color in (("attack", "blue"), ("defend", "red")):
        scene = f"{role}-planted-{letter}"
        square(scene, site, color)
        compare(scene, "empty", unused_site, False)
    # Attack and defuse actions are both red. Their lettering must still differ.
    compare(f"defend-planted-{letter}", "attack-sites", site, True)
site_plate, site_sky = square("defend-sites", left_site, "blue")
bomb_plate, bomb_sky = square("attack-ground", far_bomb, "blue")
assert bomb_sky > site_sky + 10, "Fixture needs different sky brightness behind the two markers"
transmitted = (bomb_plate - site_plate) / (bomb_sky - site_sky)
assert .15 < transmitted < .85, ("expected translucent backing plates", transmitted)
square("attack-far-carrier", far_bomb, "blue")
compare("attack-far-carrier", "attack-ground", far_bomb, True)
square("attack-tracked-carrier", tracked_bomb, "blue")
compare("attack-tracked-carrier", "attack-sites", far_bomb, False)
for state in ("defend-unplanted", "defend-ground-injected", "defend-carried-injected"):
    compare(state, "defend-sites", far_bomb, False)
compare("own-carrier", "own-empty", overhead, False)
compare("follow-carrier", "follow-empty", overhead, False)
print(json.dumps({"viewport": [width, height], "markerSizes": dimensions,
                  "plateTransmission": transmitted, "changedPixels": counts}, indent=2))
