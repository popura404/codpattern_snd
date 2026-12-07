"""Check paired real-client screenshots of S&D world markers; needs Pillow."""
import json
import math
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageStat

run = Path(sys.argv[1])
assert (run / "capture-result.txt").read_text().startswith("Captured 43 "), "Marker scenes were not captured"
photos = {p.stem: Image.open(p).convert("RGB") for p in (run / "screenshots").glob("*.png")}
width, height = photos["empty"].size
assert (width, height) == (1280, 720), ("unexpected test framebuffer", width, height)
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
marker_size = 39.5 * height / 720
focal_length = height / (2 * math.tan(math.radians(35)))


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


def compare(a, b, region, visible, same_plate=False):
    a_image, a_sky = crop_marker(a, region)
    b_image, b_sky = crop_marker(b, region)
    # Halve signed (image - sky) differences to fit into unsigned channels.
    a_detail = ImageChops.subtract(a_image, a_sky, scale=2, offset=128)
    b_detail = ImageChops.subtract(b_image, b_sky, scale=2, offset=128)
    mask = change_mask(a_detail, b_detail, 16)
    if same_plate:
        # A subpixel projection change can cover one extra outer column. Verify both outlines
        # register to one pixel, then compare the complete shared footprint, including the text.
        first = change_mask(a_image, a_sky, 32).getbbox()
        second = change_mask(b_image, b_sky, 32).getbbox()
        assert first and second and max(abs(x - y) for x, y in zip(first, second)) <= 1, (
            a, b, "role swap moved or resized the plate", first, second)
        mask = mask.crop((max(first[0], second[0]), max(first[1], second[1]),
                          min(first[2], second[2]), min(first[3], second[3])))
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
    expected = marker_size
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
    for role, color in (("attack", "red"), ("defend", "blue")):
        square(f"{role}-sites", site, color)
        square(f"{role}-sites-swapped", site, color)
        compare(f"{role}-sites-swapped", f"{role}-sites", site, False, same_plate=True)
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


def marker_box(x, y):
    pad = marker_size * .65
    return tuple(round(v) for v in (x - pad, y - pad, x + pad, y + pad))


def stone_bounds(scene):
    # The neutral stone silhouette contrasts with the blue sky even if a label covers its interior.
    region = (round(width * .23), round(height * .27), round(width * .45), round(height * .65))
    r, _, b = photos[scene].crop(region).split()
    return ImageChops.difference(r, b).point(lambda v: 255 if v < 20 else 0).getbbox()


wall_reference = stone_bounds("depth-empty")
assert wall_reference, "Missing stone wall in the depth control"
for scene in ("depth-visible", "depth-obstacles", "depth-hidden", "depth-wall-B", "depth-wall-ground"):
    box = stone_bounds(scene)
    assert box and max(abs(v - w) for v, w in zip(box, wall_reference)) <= 1, (
        "camera moved between paired screenshots", scene, wall_reference, box)


wall_box = marker_box(width / 2 - focal_length * 10 / 24, height / 2)
player_box = marker_box(width / 2 + focal_length * 1.5 / 4, height / 2 + focal_length * .10 / 4)


def local_mask(scene, baseline, box, threshold=18):
    return change_mask(photos[scene].crop(box), photos[baseline].crop(box), threshold)


for box in (wall_box, player_box):
    visible = local_mask("depth-visible", "depth-empty", box)
    assert visible.histogram()[255] > .60 * marker_size ** 2, ("missing full label in front", box)

# At the same point behind the stone, only a short, colored identifier should appear.
for title, scene, color in (("A", "depth-hidden", "red"), ("B", "depth-wall-B", "red"),
                            ("C4", "depth-wall-ground", "blue")):
    hint = local_mask(scene, "depth-empty", wall_box)
    bounds = hint.getbbox()
    assert bounds, (title, "missing marker behind stone")
    w, h = bounds[2] - bounds[0], bounds[3] - bounds[1]
    dimensions[f"wall {title}"] = [w, h]
    assert .2 * marker_size < w < .85 * marker_size and .25 * marker_size < h < .65 * marker_size, (
        title, "wall hint should be smaller than the full label", w, h)
    r, _, b = photos[scene].crop(wall_box).split()
    accent = ImageChops.subtract(r, b) if color == "red" else ImageChops.subtract(b, r)
    glyph = ImageChops.multiply(hint, accent.point(lambda v: 255 if v > 40 else 0))
    assert glyph.histogram()[255] >= 15, (title, "missing colored identifier")
assert local_mask("depth-hidden", "depth-wall-B", wall_box).histogram()[255] >= 15, "A and B show the same wall glyph"
for scene in ("depth-defend-ground", "depth-defend-carried"):
    assert local_mask(scene, "depth-empty", wall_box).histogram()[255] < 12, (scene, "hidden C4 leaked through wall")

# Check the opaque interior of the foreground player's model, excluding its animated silhouette.
for box, visible, occluded, background in (
        (player_box, "depth-visible", "depth-hidden", "depth-obstacles"),
        (wall_box, "depth-hidden", "depth-wall-player-A", "depth-wall-player-empty")):
    model = local_mask(background, "depth-empty", box, 24).filter(ImageFilter.MinFilter(5))
    area = ImageChops.multiply(local_mask(visible, "depth-empty", box), model)
    # Idle animation shifts the skin's texels by a pixel. Count new colors only inside the
    # original marker footprint, where a leaked glyph or backing plate would change the skin.
    actor, baseline = photos[occluded].crop(box), photos[background].crop(box)
    residue = area
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            residue = ImageChops.darker(residue, change_mask(actor, ImageChops.offset(baseline, dx, dy), 18))
    before, after = area.histogram()[255], residue.histogram()[255]
    counts[f"{occluded} before / behind player"] = [before, after]
    assert before > (200 if box == wall_box else .60 * marker_size ** 2), (occluded, "player missed marker", before)
    assert after < max(8, .015 * before), (occluded, "marker visible through player", after)


def plate_contrast(x):
    # Sample the sides of the plate, outside the glyphs, the crosshair and its attack indicator.
    y = height / 2
    patches = []
    for side in (-1, 1):
        mid = x + side * marker_size * .38
        box = (round(mid - marker_size * .045), round(y - marker_size * .3),
               round(mid + marker_size * .045), round(y + marker_size * .3))
        difference = ImageChops.difference(photos["focus-pair"].crop(box), photos["focus-empty"].crop(box))
        patches.extend(difference.convert("L").tobytes())
    return sorted(patches)[len(patches) // 2]


focused = plate_contrast(width / 2)
peripheral = plate_contrast(width / 2 + focal_length * 42 / 120)
counts["plateContrast center / peripheral"] = [focused, peripheral]
assert peripheral > 25 and focused < peripheral * .8, ("expected faded marker at crosshair", focused, peripheral)

region = (.60, .44, .68, .56)
zoom_bounds = []
for scene in ("focus-pair", "focus-zoom"):
    square(scene, region, "red")
    foreground, sky = crop_marker(scene, region)
    zoom_bounds.append(change_mask(foreground, sky, 32).getbbox())
normal, narrow = zoom_bounds
assert max(abs(a - b) for a, b in zip(normal, narrow)) <= 2, (
    "marker edges moved at fixed screen position between 70 and 35 degrees", normal, narrow)


def floor_outline(scene, site, color):
    # The first-person camera looks straight down from (8.5, 257.62, 8.5), with a vertical FOV of 70°.
    # Determine the expected four outer edges independently of the captured colors.
    blocks_to_pixels = height / (2 * math.tan(math.radians(35)) * (257.62 - 242))
    x, z, w, d = (11, 6, 7, 5) if site == "A" else (1, 5, 4, 7)
    right = round(width / 2 + (8.5 - x) * blocks_to_pixels)
    bottom = round(height / 2 + (8.5 - z) * blocks_to_pixels)
    left = round(right - w * blocks_to_pixels)
    top = round(bottom - d * blocks_to_pixels)
    image = photos[scene]
    r, _, b = image.split()
    red = ImageChops.subtract(r, b)
    blue = ImageChops.subtract(b, r)
    accent = (red if color == "red" else blue) if color else ImageChops.lighter(red, blue)
    mask = ImageChops.multiply(accent.point(lambda c: 255 if c > 38 else 0),
                               change_mask(image, photos["floor-empty"], 25))
    tolerance = max(3, round(.27 * blocks_to_pixels))
    if color is None:
        area = mask.crop((left - tolerance, top - tolerance, right + tolerance, bottom + tolerance))
        assert area.histogram()[255] < 12, (scene, site, "inactive site still visible")
        return

    for y in (top, bottom):
        edge = mask.crop((left + tolerance, y - tolerance, right - tolerance, y + tolerance + 1))
        assert sum(edge.getprojection()[0]) > edge.width * .70, (scene, site, y, "missing horizontal border", color)
    for x_edge in (left, right):
        edge = mask.crop((x_edge - tolerance, top + tolerance, x_edge + tolerance + 1, bottom - tolerance))
        assert sum(edge.getprojection()[1]) > edge.height * .85, (scene, site, x_edge, "missing vertical border", color)

    # Exclude the floating action label from the empty-interior check. Its higher world Y shifts its projection.
    label_x = round(width / 2 + (8.5 - x - w / 2) * blocks_to_pixels * (257.62 - 242) / (257.62 - 243.1))
    pad = round(height * .05)
    mask.paste(0, (label_x - pad, height // 2 - pad, label_x + pad, height // 2 + pad))
    inset = round(.45 * blocks_to_pixels)
    inside = mask.crop((left + inset, top + inset, right - inset, bottom - inset))
    assert inside.histogram()[255] < 12, (scene, site, "expected hollow border")
    if site == "A":
        # The stone block above the middle of A's far edge occludes this portion of the line.
        center = (left + right) // 2
        half = max(1, round(.15 * blocks_to_pixels))
        hidden = mask.crop((center - half, top - tolerance, center + half + 1, top + tolerance + 1))
        assert hidden.histogram()[255] < 3, (scene, site, "ground marking visible through stone")


for letter in ("A", "B"):
    floor_outline("attack-floor-sites", letter, "red")
    floor_outline("defend-floor-sites", letter, "blue")
    for planted in ("A", "B"):
        for role, color in (("attack", "blue"), ("defend", "red")):
            floor_outline(f"{role}-floor-planted-{planted}", letter, color if letter == planted else None)


def new_red_pixels(view):
    image = photos[f"{view}-floor-outline"]
    r, _, b = image.split()
    red = ImageChops.subtract(r, b).point(lambda c: 255 if c > 38 else 0)
    return ImageChops.multiply(red, change_mask(image, photos[f"{view}-floor-labels"], 25))


# The side camera is at (8.5, 249.62, -7.5), facing +Z and pitched down 25°.
def wall_projection(x, z):
    tilt = math.radians(25)
    dy, dz = 242 - 249.62, z + 7.5
    depth = dz * math.cos(tilt) - dy * math.sin(tilt)
    scale = height / (2 * math.tan(math.radians(35)) * depth)
    return (round(width / 2 + (8.5 - x) * scale),
            round(height / 2 - (dy * math.cos(tilt) + dz * math.sin(tilt)) * scale))


def wall_pixels(points):
    region = Image.new("L", wall.size)
    ImageDraw.Draw(region).polygon([wall_projection(x, z) for x, z in points], fill=255)
    return ImageChops.multiply(wall, region).histogram()[255]


wall = new_red_pixels("wall")
# Rays to B intersect the wall. A's shadow ends along the ray through its corner (x=12, z=1).
blocked_b = wall_pixels([(0.8, 4.8), (5.2, 4.8), (5.2, 12.2), (0.8, 12.2)])
blocked_a = wall_pixels([(10.8, 5.8), (13.7, 5.8), (15.8, 11.2), (10.8, 11.2)])
exposed_a = wall_pixels([(16.7, 5.8), (18.2, 5.8), (18.2, 11.2), (16.7, 11.2)])
assert blocked_b < 12 and blocked_a < 12, ("floor border visible through wall", blocked_b, blocked_a)
assert exposed_a > max(30, 90 * (height / 720) ** 2), ("exposed A border missing", exposed_a)

# B is centered above this camera. Its far edge has no floor directly underneath it.
underside = new_red_pixels("below").crop((width // 3, height // 5, width * 2 // 3, height * 4 // 5))
assert underside.histogram()[255] < 12, ("back face visible through the floor slot", underside.histogram()[255])
counts.update({"wallBlockedB": blocked_b, "wallBlockedA": blocked_a, "wallExposedA": exposed_a,
               "belowFloor": underside.histogram()[255]})
print(json.dumps({"viewport": [width, height], "markerSizes": dimensions,
                  "plateTransmission": transmitted, "changedPixels": counts}, indent=2))
