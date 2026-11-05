"""Prepare a new client fixture from a stopped, tool-deployed smoke world; never overwrite a run."""
import argparse
import json
import re
import shutil
from pathlib import Path

project = Path(__file__).resolve().parent.parent
build = (project / "build").resolve()
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("run_id", nargs="?", default="c4-ui-smoke")
parser.add_argument("--world-from", type=Path,
                    default=build / "bomb-ui-grace-final/saves/snd-smoke")
args = parser.parse_args()
if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]*", args.run_id):
    parser.error("run_id must be a directory name using letters, numbers, underscores or dashes")
source = args.world_from.resolve()
target = (build / args.run_id).resolve()
assert source.is_relative_to(build) and source.is_dir() and (source / "level.dat").is_file(), \
    "Use an existing stopped smoke world under this project's build directory"
assert target.is_relative_to(build) and not target.exists(), "Existing runs are never overwritten"
world = target / "saves/snd-smoke"
shutil.copytree(source, world, ignore=shutil.ignore_patterns("session.lock"))
options = source.parent.parent / "options.txt"
if options.is_file():
    shutil.copy2(options, target / "options.txt")
rules = world / "serverconfig/codpattern_snd-server.toml"
rules.parent.mkdir(parents=True, exist_ok=True)
values = {"firstWarmupSeconds": 1, "warmupSeconds": 1, "actionSeconds": 120,
          "roundResultSeconds": 5, "matchResultSeconds": 5, "roundsToWin": 6,
          "plantSeconds": 5, "defuseSeconds": 5, "fuseSeconds": 20}
rules.write_text("[match]\n" + "".join(f"{key} = {value}\n" for key, value in values.items()), encoding="utf-8")
(target / "fixture.json").write_text(json.dumps({"worldSource": str(source), "rules": values,
    "participants": "One real Minecraft client and one synthetic server player",
    "deployment": "Copied existing tool-deployed arena; no deployment commands"}, indent=2), encoding="utf-8")
print(target)
print("Run: .\\gradlew.bat --offline --no-daemon -I scripts/c4-smoke.init.gradle "
      f"-Pc4SmokeDir=build/{args.run_id} runClient")
