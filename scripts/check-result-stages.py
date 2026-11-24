"""Check score and roster timing in the real 6v6 Chinese result captures (requires Pillow)."""
import json
import sys
from pathlib import Path

from PIL import Image, ImageChops

run = Path(sys.argv[1])
evidence = json.loads((run / "result.json").read_text(encoding="utf-8"))
assert evidence["success"], evidence.get("error")
white = (231, 239, 237)
friendly, hostile = (114, 190, 255), (255, 121, 117)


def ink(image, rgb):
    channels = [channel.point(lambda value, c=c: 255 if abs(value - c) <= 6 else 0)
                for channel, c in zip(image.split(), rgb)]
    return ImageChops.darker(ImageChops.darker(channels[0], channels[1]), channels[2])


def count(mask):
    return mask.histogram()[255]


def crop(image, left, top, right, bottom):
    w, h = image.size
    return image.crop((round(w * left), round(h * top), round(w * right), round(h * bottom)))


def bands(mask):
    # Sample only the numeric columns, since long player names may occupy two lines.
    rows = [y for y in range(mask.height) if count(mask.crop((0, y, mask.width, y + 1))) >= 8]
    return sum(i == 0 or y - rows[i - 1] > 3 for i, y in enumerate(rows))


for scene in ("round-1", "round-2", "final"):
    final = scene == "final"
    intro = "one-second" if final else "half-second"
    stages = {}
    required = [intro, "stable", "last"]
    if final:
        required.extend(["before-outcome", "half-second", "after-outcome", "before-standings",
                         "switch-to-standings", "after-standings"])
    for stage in required:
        with Image.open(run / "screenshots" / f"snd-hud-{scene}-{stage}.png") as shot:
            stages[stage] = shot.convert("RGB")
    early, stable, late = (stages[k] for k in (intro, "stable", "last"))
    state = evidence[scene + "Result"]
    won = state["viewerTeam"] == state["winner"]
    if final:
        assert state["durationTicks"] == 250, (scene, state["durationTicks"])
        title = (213, 252, 255) if won else (255, 231, 215)
        for stage, tick in (("before-outcome", 8), ("half-second", 10), ("after-outcome", 15),
                            ("before-standings", 125), ("switch-to-standings", 130), ("after-standings", 135)):
            observed = evidence[f"final-{stage}ElapsedTicks"]
            assert tick <= observed < tick + 5, (stage, "missed boundary capture", tick, observed)
    else:
        title = (202, 238, 255) if won else (251, 212, 205)
        assert state["durationTicks"] == 120, (scene, state["durationTicks"])
        for image in (early, stable, late):
            footer = crop(image, .38, 1 - 19 / state["guiHeight"], .62, 1 - 6 / state["guiHeight"])
            assert count(ink(footer, (182, 198, 200))) < 16, (scene, "unexpected countdown in the footer")
    title_mask = ink(crop(early, .2, .08, .8, .72), title)
    early_title = count(title_mask)
    assert early_title >= 150, (scene, "missing early outcome", early_title)
    if final:
        for stage in ("before-outcome", "after-outcome", "before-standings", "after-standings"):
            frame = ink(crop(stages[stage], .2, .08, .8, .72), title)
            matching = count(ImageChops.darker(frame, title_mask))
            if stage in ("after-outcome", "before-standings"):
                assert matching > early_title * .85, (stage, "missing title on first page", matching)
            else:
                assert matching < early_title * .03, (stage, "unexpected title outside first page", matching)
    for left, right in ((.31, .47), (.79, .95)):
        early_rows, full_rows, late_rows = [ink(crop(image, left, .34 if final else .42, right, .94), white)
                                            for image in (early, stable, late)]
        n = count(full_rows)
        assert bands(full_rows) == 6 and n > 500, (scene, left, "expected six player rows", bands(full_rows), n)
        assert count(ImageChops.darker(full_rows, early_rows)) < n * .03, (scene, left, "roster visible too soon")
        assert count(ImageChops.darker(full_rows, late_rows)) >= n * .94, (scene, left, "late roster changed")
        if final:
            for stage in ("before-standings", "after-standings"):
                frame = ink(crop(stages[stage], left, .34, right, .94), white)
                overlap = count(ImageChops.darker(frame, full_rows))
                if stage == "after-standings":
                    assert overlap >= n * .85, (stage, left, "second page missing rows", overlap)
                else:
                    assert overlap < n * .03, (stage, left, "roster on first page", overlap)
    for color in (friendly, hostile):
        before, after = [ink(crop(image, .2, .1, .8, .47), color) for image in (early, stable)]
        n = count(after)
        assert n >= 60, (scene, "missing team score", color, n)
        assert count(ImageChops.darker(before, after)) < n * .04, (scene, "score visible too soon", color)
    print(f"{scene}: outcome before the score, six rows per side in the stable and late frames")
