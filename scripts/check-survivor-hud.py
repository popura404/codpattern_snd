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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run", type=Path, help="Client fixture directory containing result.json and screenshots/")
    run = parser.parse_args().run
    result = json.loads((run / "result.json").read_text(encoding="utf-8"))
    assert result["success"], "The HUD fixture did not finish"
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
