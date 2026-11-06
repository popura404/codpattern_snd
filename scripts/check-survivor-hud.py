"""Check visible player slots and the short count callout in a completed HUD client run."""
import argparse
import json
from pathlib import Path

from PIL import Image


ICON = {(235, 105, 107): "red", (102, 169, 239): "blue", (229, 232, 235): "white"}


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
    colors = crop.getcolors(crop.width * crop.height)
    # Font compositing can shift the nominal text colors by a few RGB levels in the framebuffer.
    def matches(expected):
        return sum(n for n, rgb in colors if all(abs(a - b) <= 4 for a, b in zip(rgb, expected))) >= 6
    return all(matches(rgb) for rgb in ((244, 244, 242), (255, 155, 152), (156, 211, 255)))


def bomb_marker(image, middle, y):
    found = []
    for rgb, state in (((192, 199, 205), "neutral"), ((243, 173, 93), "armed")):
        points = [(x, py) for x in range(middle - 16, middle + 17) for py in range(y - 13, y + 14)
                  if image.getpixel((x, py)) == rgb]
        if len(points) >= 16:
            xs = [x for x, _ in points]
            assert min(xs) < middle <= max(xs), f"{state} C4 did not straddle the screen center"
            found.append(state)
    assert len(found) <= 1, f"Both C4 states visible: {found}"
    return found[0] if found else None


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
    run = parser.parse_args().run
    result = json.loads((run / "result.json").read_text(encoding="utf-8"))
    assert result["success"], "The HUD fixture did not finish"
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
    own = result["openingIcons"]["viewerFaction"]
    enemy = {"red": "blue", "blue": "red"}[own]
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
    if own == "blue":
        expected["planted-2v2"] = ([own, own], [enemy, enemy], False)
        expected["planted-no-attackers"] = (["white", own], ["white", "white"], False)
    for label, goal in expected.items():
        path = run / "screenshots" / f"snd-hud-{label}.png"
        with Image.open(path) as captured:
            image = captured.convert("RGB")
        middle, y = image.width // 2, round(image.height * 0.22)
        observed = (*visible_slots(image, middle, y), has_count(image, middle, y))
        assert observed == goal, f"{label}: expected {goal}, found {observed}"
        marker = bomb_marker(image, middle, y)
        expected_marker = ("armed" if label.startswith("planted-") else "neutral") if goal[0] else None
        assert marker == expected_marker, f"{label}: expected C4 {expected_marker}, found {marker}"
        print(f"{label}: left={observed[0]}, right={observed[1]}, count={observed[2]}, C4={marker}")


if __name__ == "__main__":
    main()
