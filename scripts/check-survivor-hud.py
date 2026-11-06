"""Check visible player slots and the short count callout in a completed HUD client run."""
import argparse
import json
from pathlib import Path

from PIL import Image


ICON = {(235, 105, 107): "red", (102, 169, 239): "blue", (229, 232, 235): "white"}
FRIENDLY = (114, 190, 255)
HOSTILE = (255, 121, 117)


def visible_slots(image, middle, y):
    """Read clusters of sprite pixels near the 22% line, independent of icon spacing."""
    slots = []
    for rgb, label in ICON.items():
        columns = []
        for x in range(middle - 100, middle + 101):
            rows = [py for py in range(y - 20, y + 21) if image.getpixel((x, py)) == rgb]
            if rows:
                columns.append((x, rows))
        groups = []
        for x, rows in columns:
            if not groups or x - groups[-1][-1][0] > 4:
                groups.append([])
            groups[-1].append((x, rows))
        for group in groups:
            rows = [py for _, ys in group for py in ys]
            if len(rows) >= 30:
                assert abs((min(rows) + max(rows)) / 2 - y) <= 5, f"{label} off the requested height: {rows}"
                slots.append(((group[0][0] + group[-1][0]) // 2, label))
    return [label for x, label in sorted(slots) if x < middle], [label for x, label in sorted(slots) if x >= middle]


def has_count(image, middle, y):
    # The opaque middle 'V' is unique to the transient label here. Check its two team-colored digits as well.
    crop = image.crop((middle - 36, y + 17, middle + 37, y + 43))
    # Font compositing can shift the nominal text colors by a few RGB levels in the framebuffer.
    def matches(region, expected):
        colors = region.getcolors(region.width * region.height)
        return sum(n for n, rgb in colors if all(abs(a - b) <= 4 for a, b in zip(rgb, expected))) >= 6
    half = crop.width // 2
    return (matches(crop, (244, 244, 242))
            and matches(crop.crop((0, 0, half, crop.height)), FRIENDLY)
            and matches(crop.crop((half, 0, crop.width, crop.height)), HOSTILE))


def check_score_and_feed(image, viewer):
    # This 1280x720 fixture uses GUI scale 2. The score rows are ordered KORTAC, SPECGRU.
    assert image.size == (1280, 720)
    for team, y in (("red", 152), ("blue", 194)):
        r, _, b = image.getpixel((18, y))  # Inside the row's translucent left edge.
        assert (b - r if team == viewer else r - b) > 40, f"Unexpected {team} score color {(r, b)} for {viewer}"

    # The local player just killed HudEnemyA. Check both names on their own side of the weapon icon.
    for box, expected in (((16, 280, 110, 324), FRIENDLY), ((127, 280, 300, 324), HOSTILE)):
        name = image.crop(box)
        matches = sum(n for n, rgb in name.getcolors(name.width * name.height)
                      if all(abs(a - b) <= 5 for a, b in zip(rgb, expected)))
        assert matches >= 24, f"Missing kill-feed name in {expected} at {box}"


def bomb_marker(image, middle, y):
    # The opaque orange glyph varies in brightness while preserving the hue of its source RGB (243, 173, 93).
    pixels = {}
    for x in range(middle - 21, middle + 22):
        for py in range(y - 16, y + 17):
            rgb = image.getpixel((x, py))
            r, g, b = rgb
            if rgb == (192, 199, 205) or (187 <= r <= 244 and abs(g - r * 173 / 243) < 2 and abs(b - r * 93 / 243) < 2):
                pixels.setdefault(rgb, []).append((x, py))
    found = {}
    for rgb, points in sorted(pixels.items(), key=lambda entry: -len(entry[1])):
        if len(points) < 16:
            break
        state = "neutral" if rgb == (192, 199, 205) else "armed"
        if state in found:
            continue
        xs, ys = zip(*points)
        assert min(xs) < middle <= max(xs), f"{state} C4 did not straddle the screen center"
        found[state] = (state, max(xs) - min(xs) + 1, max(ys) - min(ys) + 1, rgb[0])
    assert len(found) <= 1, f"Both C4 states visible: {found}"
    return next(iter(found.values()), None)


def check_planted_pulse(run, ticks):
    assert len(ticks) >= 16 and all(a < b for a, b in zip(ticks, ticks[1:])), "Insufficient distinct planted frames"
    extrema = []
    for i, tick in enumerate(ticks):
        path = run / "screenshots" / f"snd-hud-planted-pulse-{i:02}.png"
        with Image.open(path) as captured:
            image = captured.convert("RGB")
        marker = bomb_marker(image, image.width // 2, round(image.height * 0.22))
        assert marker and marker[0] == "armed", f"{path.name}: missing centered orange C4"
        _, width, height, red = marker
        # Pick one extreme per visit to the dim or bright end of the pulse.
        if red <= 200 or red >= 234:
            bright = red >= 234
            sample = (bright, tick, width, height, red)
            if not extrema or extrema[-1][0] != bright:
                extrema.append(sample)
            elif (bright and red > extrema[-1][4]) or (not bright and red < extrema[-1][4]):
                extrema[-1] = sample
    assert len(extrema) >= 4, f"Expected repeated bright/dim cycles, got {extrema}"
    for a, b in zip(extrema, extrema[1:]):
        high, low = (a, b) if a[0] else (b, a)
        assert high[2] >= low[2] * 1.12 and high[3] > low[3], f"C4 did not expand/contract: {a}, {b}"
    for a, b in zip(extrema, extrema[2:]):
        assert abs(b[1] - a[1] - 28) <= 6, f"Expected a 28-tick cycle: {a}, {b}"
    print(f"Planted C4 extrema (bright, tick, width, height, red): {extrema}")


def check_small_gun_card(run, result):
    """Check the visible left edge and bottom margin against the 854x480 Zombies layout."""
    viewport = result["smallGunCard"]["viewport"]
    assert viewport["framebuffer"] == [854, 480] and viewport["gui"] == [427, 240]
    assert viewport["guiScale"] == 2
    with Image.open(run / "screenshots/snd-hud-small-gun-card.png") as captured:
        image = captured.convert("RGB")
    assert image.size == (854, 480)
    # Zombies uses 30% of the framebuffer width (256.2 px) and a 24 px right/bottom margin.
    # Its 2 px left trim contrasts with the dark panel immediately to the right of it.
    def has_trim(y):
        border = sum(image.getpixel((574, y)))
        interior = sum(image.getpixel((578, y)))
        return border - interior > 120

    rows = [y for y in range(387, 459) if has_trim(y)]
    assert len(rows) >= 64 and abs(rows[0] - 389) <= 1 and abs(rows[-1] - 455) <= 1, (
        f"Expected gun-card trim at x=574, y=389..455; observed y={rows}")
    print(f"854x480 @2: gun-card trim at x=574, y={rows[0]}..{rows[-1]}; right anchor x=830")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path, help="Client fixture directory containing result.json and screenshots/")
    parser.add_argument("--require-pulse", action="store_true", help="Require multi-frame planted C4 evidence from a blue-team run")
    args = parser.parse_args()
    run = args.run
    result = json.loads((run / "result.json").read_text(encoding="utf-8"))
    assert result["success"], "The HUD fixture did not finish"
    if args.require_pulse or "plantedPulseTicks" in result:
        assert "plantedPulseTicks" in result, "Missing multi-frame planted C4 evidence"
        check_planted_pulse(run, result["plantedPulseTicks"])
    if "smallGunCard" in result:
        check_small_gun_card(run, result)
        return
    if "stockOwner" in result:
        owner, follow = result["stockOwner"], result["stockFollow"]
        assert owner["stockOverlayFrames"] >= 3 and follow["stockOverlayFrames"] == 0 and follow["firstPersonFrames"] >= 4
        assert owner["hand"]["gun"] == "tacz:ak47" and owner["slotCounts"] == [2, 3]
        assert follow["hand"]["gun"] == "tacz:m4a1" and follow["hand"]["magazine"] == 11 and follow["hand"]["reserve"] == 73
        assert follow["slotCounts"] == ["4", "1"]
        with Image.open(run / "screenshots/snd-hud-stock-live.png") as captured:
            assert captured.size == (640, 480)
        with Image.open(run / "screenshots/snd-hud-stock-follow.png") as captured:
            assert captured.size == (640, 480)
            gun = captured.convert("RGB").crop((406, 392, 484, 418))
        # Check the actual teammate's gun sprite, so a blank panel or the owner's AK47 cannot pass.
        texture = run / "tacz/tacz_default_gun/assets/tacz/textures/gun/hud/m4a1.png"
        with Image.open(texture) as source:
            reference = source.convert("RGBA").resize(gun.size, Image.Resampling.NEAREST)
        opaque = [p for p in ((x, y) for y in range(gun.height) for x in range(gun.width))
                  if reference.getpixel(p)[3] == 255]
        matched = sum(max(abs(a - b) for a, b in zip(gun.getpixel(p), reference.getpixel(p))) <= 8 for p in opaque)
        assert matched >= len(opaque) * .75, f"M4A1: only {matched}/{len(opaque)} opaque sprite pixels match"
        print(f"640x480 @2: owner TaCZ HUD; FOLLOW M4A1 ({matched}/{len(opaque)} pixels), 11/73 ammo, slots 4/1")
        return
    own, enemy = "blue", "red"
    expected = {
        "live-0-0": ([own, own], [enemy, enemy], False),
        "remaining-2v1-pulse": ([own, own], [enemy, "white"], True),
        "remaining-2v1-icons": ([own, own], [enemy, "white"], False),
        "narrow-feed-and-equipment": ([own, own], [enemy, "white"], False),
        "round-won": ([], [], False),
        "warmup-after-one-win": ([], [], False),
        "death-killer-only": ([], [], False),
        "follow-teammate-equipment": (["white", own], [enemy, enemy], False),
        "after-exit": ([], [], False),
    }
    if result["openingIcons"]["viewerFaction"] == "blue":
        expected["planted-2v2"] = ([own, own], [enemy, enemy], False)
        expected["planted-no-attackers"] = (["white", own], ["white", "white"], False)
    for label, goal in expected.items():
        path = run / "screenshots" / f"snd-hud-{label}.png"
        with Image.open(path) as captured:
            image = captured.convert("RGB")
        middle, y = image.width // 2, round(image.height * 0.22)
        observed = (*visible_slots(image, middle, y), has_count(image, middle, y))
        assert observed == goal, f"{label}: expected {goal}, found {observed}"
        if label == "remaining-2v1-icons":
            check_score_and_feed(image, result["openingIcons"]["viewerFaction"])
        marker = bomb_marker(image, middle, y)
        expected_marker = ("armed" if label.startswith("planted-") else "neutral") if goal[0] else None
        assert (marker[0] if marker else None) == expected_marker, f"{label}: expected C4 {expected_marker}, found {marker}"
        print(f"{label}: left={observed[0]}, right={observed[1]}, count={observed[2]}, C4={marker}")


if __name__ == "__main__":
    main()
