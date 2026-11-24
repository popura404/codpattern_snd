import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
import tomllib
import zipfile
from pathlib import Path

project = Path(__file__).resolve().parents[1]
smoke = project / "build/production-smoke"
baseline = project.parent / "codPattern/build/zombies-compat-audit/runtime-plain"
parser = argparse.ArgumentParser(description="Run an S&D release in the real Forge SRG server runtime.")
parser.add_argument("run_id", help="Unique run directory suffix. Existing runs are never overwritten.")
parser.add_argument("expected_sha256", help="SHA-256 of the final release JAR.")
parser.add_argument("--addon", type=Path, help="S&D release JAR, defaults to build/libs for --addon-version.")
parser.add_argument("--addon-version", default="0.7.13b", help="Expected S&D version in the release metadata")
parser.add_argument("--codpattern-jar", type=Path, help="Test a specific CodPattern release JAR against the addon's dependency range.")
parser.add_argument("--with-zombies", type=Path, nargs="?",
                    const=project.parent / "zombies-addon/build/libs/codpattern-zombies-0.2.7b.jar",
                    help="Also load this CDPZ release in the isolated server.")
parser.add_argument("--expected-tests", type=int, help="Expected registered tests; defaults to the release version or current source annotations.")
parser.add_argument("--world-from", type=Path,
                    help="Copy a stopped world from this smoke directory into the new isolated runtime.")
parser.add_argument("--timeout", type=int, default=600)
parser.add_argument("--prepare-only", action="store_true", help="Prepare the isolated runtime without starting Java.")
args = parser.parse_args()
if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]*", args.run_id):
    parser.error("run_id must use only letters, numbers, underscores and dashes")
if not re.fullmatch(r"[0-9a-fA-F]{64}", args.expected_sha256):
    parser.error("expected_sha256 must contain exactly 64 hexadecimal digits")
addon = (args.addon or project / f"build/libs/codpattern-snd-{args.addon_version}.jar").resolve()
expected = args.expected_sha256.lower()

def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

assert sha256(addon) == expected, "Release jar mismatch"
sources = project / "src/main/java/com/cdp/codpattern/snd/gametest"
release_test_counts = {"0.2.1": 6, "0.3.0": 9, "0.3.1": 9, "0.3.2": 9, "0.4.0": 10, "0.4.1": 11, "0.5.0": 14, "0.6.0": 14, "0.6.0b": 14, "0.6.1b": 14, "0.6.2b": 14, "0.6.3b": 14, "0.6.4b": 14, "0.6.5b": 14, "0.6.6b": 14, "0.7.0b": 15, "0.7.1b": 16, "0.7.2b": 17, "0.7.3b": 17, "0.7.4b": 17, "0.7.5b": 17, "0.7.6b": 18, "0.7.7b": 18, "0.7.8b": 18, "0.7.9b": 18, "0.7.10b": 18, "0.7.11b": 18, "0.7.12b": 18, "0.7.13b": 19}
source_test_count = sum(len(re.findall(r"@GameTest\s*\(", source.read_text(encoding="utf-8")))
                        for source in sources.glob("*GameTests.java"))
release = tuple(map(int, args.addon_version.removesuffix("b").split("."))) if args.addon_version in release_test_counts else ()
test_count = args.expected_tests if args.expected_tests is not None else release_test_counts.get(args.addon_version, source_test_count)
assert test_count >= 2, "Run at least the room and deployment test suites"
if args.addon_version in release_test_counts:
    assert test_count == release_test_counts[args.addon_version], "Test count does not match the selected release"
assert args.timeout > 0, "Timeout must be positive"
target = smoke / f"run-{args.run_id}"
world_source = args.world_from.resolve() if args.world_from else None
if world_source:
    assert world_source.is_relative_to(smoke.resolve()), "Only an isolated production smoke world may be reused"
    assert world_source.name == "world" and world_source.parent.name.startswith("run-"), "Expected an existing run's world"
    assert world_source.is_dir() and (world_source / "level.dat").is_file(), "Source world is not complete"

def windows_path(path):
    if path.startswith("/mnt/e/"):
        return "E:/" + path[len("/mnt/e/"):]
    if re.match(r"^[A-Za-z]:[/\\]", path):
        return path
    raise ValueError(path)

legacy = [windows_path(line) for line in (baseline / "legacy-classpath.txt").read_text().splitlines() if line]
assert all(Path(path).is_file() for path in legacy)
java = r"C:\Program Files\Java\jdk-17\bin\java.exe"
with zipfile.ZipFile(addon) as jar:
    metadata = tomllib.loads(jar.read("META-INF/mods.toml").decode("utf-8"))
    dependency, = [dep for dep in metadata["dependencies"]["codpattern_snd"] if dep["modId"] == "codpattern"]
    core_range = dependency["versionRange"]
    bounds = re.fullmatch(r"\[([A-Za-z0-9.+_-]+)(\]|,\))", core_range)
    assert bounds, f"Unsupported CodPattern dependency: {core_range}"
    core_minimum = bounds.group(1)
    exact_pin = bounds.group(2) == "]"
    if args.addon_version in {"0.7.12b", "0.7.13b"}:
        assert core_range == "[0.9.0b,)", f"Wrong CodPattern requirement for this release: {core_range}"
    elif release and release < (0, 7, 12):
        assert exact_pin, f"This historical release requires an exact CodPattern dependency: {core_range}"

def jar_versions(origin):
    with zipfile.ZipFile(origin) as jar:
        metadata = tomllib.loads(jar.read("META-INF/mods.toml").decode("utf-8"))
        versions = {}
        for mod in metadata["mods"]:
            version = mod["version"]
            if version == "${file.jarVersion}":
                manifest_version = re.search(r"^Implementation-Version:\s*([^\r\n]+)",
                                             jar.read("META-INF/MANIFEST.MF").decode("utf-8"), re.MULTILINE)
                assert manifest_version, "Missing implementation version in " + origin.name
                version = manifest_version.group(1).strip()
            versions[mod["modId"]] = version
        return versions

baseline_mods = {path: jar_versions(path) for path in (baseline / "mods").glob("*.jar")}
assert len(baseline_mods) == 2, "Baseline must contain only CodPattern and TaCZ"
baseline_core, = [path for path, versions in baseline_mods.items() if "codpattern" in versions]
tacz, = [path for path, versions in baseline_mods.items() if "tacz" in versions]
if args.codpattern_jar:
    core = args.codpattern_jar.resolve()
else:
    build_version = core_minimum if exact_pin else re.search(
        r"(?m)^codpattern_version\s*=\s*(\S+)", (project / "gradle.properties").read_text()).group(1)
    caches = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches"
    filename = f"cod-pattern-{build_version}.jar"
    modules = caches / "modules-2/files-2.1/maven.modrinth/cod-pattern" / build_version
    downloader = caches / "forge_gradle/maven_downloader/maven/modrinth/cod-pattern" / build_version
    candidates = [downloader / filename, *modules.glob(f"*/{filename}")]
    if exact_pin:
        if baseline_mods[baseline_core]["codpattern"] == build_version:
            candidates.append(baseline_core)
        candidates.append(project.parent / "codPattern/build/libs" / f"codpattern-{build_version}.jar")
    core = next((path for path in candidates if path.is_file()), None)
    assert core, f"Missing cached CodPattern {build_version}. Resolve the Gradle dependency or supply --codpattern-jar."
assert core.is_file(), f"Missing CodPattern JAR at {core}"
mods = [core, tacz, baseline / "gametest-mods/refit-production-test-bootstrap.jar", addon]
if args.with_zombies:
    mods.append(args.with_zombies.resolve())
assert all(origin.is_file() for origin in mods), "A required mod JAR is missing"
mod_versions = {}
for origin in mods:
    versions = jar_versions(origin)
    assert not (mod_versions.keys() & versions.keys()), f"Duplicate mod IDs from {origin}"
    mod_versions.update(versions)
core_version = mod_versions["codpattern"]
if not args.codpattern_jar:
    assert core_version == build_version, f"Expected {build_version} in {core.name}, got {core_version}"
if exact_pin:
    assert core_version == core_minimum, f"CodPattern {core_version} does not match {core_range}"
elif core_version != core_minimum:
    # Use the same Maven version ordering as Forge, including its qualifier and numeric rules.
    comparator, = [path for path in legacy if Path(path).name.startswith("maven-artifact-")]
    lines = subprocess.check_output([java, "-cp", comparator, "org.apache.maven.artifact.versioning.ComparableVersion",
                                    core_minimum, core_version], text=True).splitlines()
    assert any(line.strip() in (f"{core_minimum} < {core_version}", f"{core_minimum} == {core_version}")
               for line in lines), f"CodPattern {core_version} does not satisfy {core_range}"
assert mod_versions.get("codpattern_snd") == args.addon_version, mod_versions
assert mod_versions.get("tacz") == "1.1.8-hotfix2", mod_versions
with zipfile.ZipFile(addon) as jar:
    names = jar.namelist()
    # Resource checks accumulate with each release. Unlisted experimental builds use the common checks.
    if release >= (0, 7, 8):
        base = "assets/codpattern_snd/"
        events = json.loads(jar.read(base + "sounds.json"))
        # Clip duration, encoded channels and resource attenuation distance.
        clips = {"c4_countdown": (38.91, 1, 32), "c4_countdown_lead": (1.39, 1, 32)}
        if release >= (0, 7, 9):
            clips["c4_plant_alert"] = (1.851, 2, 16)
            clips["c4_defuse_start"] = (1.851, 1, 25)
        for key, (seconds, channels, distance) in clips.items():
            event = events[key.replace("c4_", "c4.", 1)]
            sound, = event["sounds"]
            if isinstance(sound, str):
                sound = {"name": sound}
            assert sound["name"] == f"codpattern_snd:{key}", f"Wrong resource for {key}"
            assert sound.get("attenuation_distance", 16) == distance, f"Wrong attenuation distance for {key}"
            assert bool(sound.get("stream")) == (key == "c4_countdown"), f"Wrong streaming mode for {key}"
            audio = jar.read(base + f"sounds/{key}.ogg")
            assert audio.startswith(b"OggS"), f"Invalid Ogg for {key}"
            header = 27 + audio[26]
            assert audio[header:header + 7] == b"\x01vorbis", f"Invalid Vorbis header for {key}"
            assert audio[header + 11] == channels, f"{key} requires {channels}-channel Vorbis"
            rate = int.from_bytes(audio[header + 12:header + 16], "little")
            last = audio.rfind(b"OggS")
            assert audio[last + 5] & 4 and rate == 48000, f"Incomplete or unexpected rate for {key}"
            frames = int.from_bytes(audio[last + 6:last + 14], "little")
            assert abs(frames / rate - seconds) < .02, f"Wrong duration for {key}: {frames / rate}s"
    if release >= (0, 7, 1):
        assert "com/cdp/codpattern/snd/client/SndPlayerMarkers.class" in names, "Missing in-match health bar renderer"
    if release >= (0, 6, 4):
        assert "com/cdp/codpattern/snd/hud/SndRoundResultHud.class" in names
        cover = jar.read("assets/codpattern_snd/textures/gui/modes/search_and_destroy_preview.png")
        assert cover.startswith(b"\x89PNG\r\n\x1a\n") and (int.from_bytes(cover[16:20], "big"),
                                                          int.from_bytes(cover[20:24], "big")) == (800, 600)
        for locale in ("en_us", "zh_cn"):
            strings = json.loads(jar.read(f"assets/codpattern_snd/lang/{locale}.json"))
            if release >= (0, 6, 5) and locale == "zh_cn":
                assert strings["mode.codpattern_snd.name"] == "搜索与摧毁", "Unexpected Chinese mode name"
            result_keys = ("round_victory", "round_defeat", "switch_sides")
            result_keys += ("ratio",) if release >= (0, 7, 11) else ("next_round_in",)
            for key in result_keys:
                assert strings[f"hud.codpattern_snd.{key}"], f"Missing {locale} round result text: {key}"
    if release >= (0, 6, 1):
        assert "com/cdp/codpattern/snd/hud/SndSurvivorHud.class" in names
        assert jar.read("assets/codpattern_snd/textures/gui/survivors.png").startswith(b"\x89PNG\r\n\x1a\n")
    for required in ["com/cdp/codpattern/snd/gametest/SndRoomGameTests.class",
                     "com/cdp/codpattern/snd/gametest/SndDeploymentGameTests.class",
                     "data/codpattern_snd/structures/empty.nbt", "codpattern_snd.mixins.json"]:
        assert required in names, "Missing packaged resource: " + required
    if release >= (0, 3, 0):
        assert "com/cdp/codpattern/snd/gametest/SndBombGameTests.class" in names, "Bomb integration tests were not packaged"
    if release >= (0, 4, 0):
        for required in ["com/cdp/codpattern/snd/c4/SndC4Content.class",
                         "com/cdp/codpattern/snd/c4/SndC4Item.class",
                         "com/cdp/codpattern/snd/c4/SndC4Entity.class",
                         "com/cdp/codpattern/snd/client/SndBombFirstPerson.class",
                         "com/cdp/codpattern/snd/client/SndBombFirstPersonPose.class",
                         "com/cdp/codpattern/snd/client/render/SndC4Model.class",
                         "com/cdp/codpattern/snd/client/render/SndC4Renderer.class",
                         "com/cdp/codpattern/snd/client/render/SndC4ItemRenderer.class",
                         "com/cdp/codpattern/snd/client/render/SndC4WorldRenderer.class",
                         "assets/codpattern_snd/models/c4/aegis.json",
                         "assets/codpattern_snd/models/item/c4.json",
                         "assets/codpattern_snd/textures/item/aegis_0.png",
                         "assets/codpattern_snd/textures/item/aegis_1.png"]:
            assert required in names and jar.getinfo(required).file_size > 0, "Missing C4 release resource: " + required
        model = json.loads(jar.read("assets/codpattern_snd/models/c4/aegis.json"))
        assert model["fps"] == 200 and model["frameCount"] == 981 and len(model["bones"]) == 41, "Incomplete AEGIS animation bake"
        views = [bone for bone in model["bones"] if bone["name"] == "idle_view"]
        assert len(views) == 1 and not views[0]["faces"], "Missing or visible C4 positioning group"
        assert model["stats"]["cubes"] == 332 and model["stats"]["meshes"] == 24 and model["stats"]["quads"] == 3522, "Incomplete AEGIS geometry bake"
        item = json.loads(jar.read("assets/codpattern_snd/models/item/c4.json"))
        assert item["parent"] == "builtin/entity", "C4 item does not use its custom renderer"
        for index in range(2):
            texture = jar.read(f"assets/codpattern_snd/textures/item/aegis_{index}.png")
            assert texture.startswith(b"\x89PNG\r\n\x1a\n"), "Invalid AEGIS texture PNG"
    manifest = jar.read("META-INF/MANIFEST.MF").decode("utf-8")
    assert "MixinConfigs: codpattern_snd.mixins.json" in manifest, "Refit guard mixin is not registered"
    if release >= (0, 4, 1):
        config = json.loads(jar.read("codpattern_snd.mixins.json"))
        refmap = json.loads(jar.read(config["refmap"]))
        for mixin in ["SndBombMovementMixin", "SndBombEntityMovementMixin", "SndBombClientMovementMixin"]:
            assert mixin in config["mixins"] + config["client"], "Missing movement guard: " + mixin
            key = "com/cdp/codpattern/snd/mixin/" + mixin
            assert refmap["mappings"].get(key), "Missing production mappings: " + mixin
        if release >= (0, 5, 0):
            for mixin in ["SndSpectatorServerMixin", "SndSpectatorMouseMixin", "SndSpectatorRenderMixin", "SndSpectatorGuiMixin", "SndSpectatorToastMixin"]:
                assert mixin in config["mixins"] + config["client"], "Missing spectator guard: " + mixin
                assert refmap["mappings"].get("com/cdp/codpattern/snd/mixin/" + mixin), "Missing spectator mappings: " + mixin
            assert "com/cdp/codpattern/snd/gametest/SndSpectatorGameTests.class" in names
smoke.mkdir(parents=True, exist_ok=True)
target.mkdir()
if world_source:
    shutil.copytree(world_source, target / "world", ignore=shutil.ignore_patterns("session.lock"))
legacy_file = target / "legacy-classpath.txt"
legacy_file.write_text("\n".join(legacy) + "\n", encoding="utf-8")
runtime_mods = target / "mods"
runtime_mods.mkdir()
mod_hashes = {}
for origin in mods:
    destination = shutil.copy2(origin, runtime_mods / origin.name)
    mod_hashes[origin.name] = sha256(Path(destination))
command = json.loads((baseline / "gametest/command.json").read_text(encoding="utf-8"))
command[0] = java
for index, value in enumerate(command[1:], 1):
    if value.startswith("-Dforge.enabledGameTestNamespaces="):
        command[index] = "-Dforge.enabledGameTestNamespaces=codpattern_snd"
    elif value.startswith("-DlegacyClassPath.file="):
        command[index] = "-DlegacyClassPath.file=" + str(legacy_file)
    elif value.startswith("-DlibraryDirectory="):
        command[index] = "-DlibraryDirectory=" + str(baseline / "libraries")
    elif command[index-1] in ["-p", "-cp"]:
        command[index] = ";".join(windows_path(path) for path in value.split(":"))
    elif command[index-1] == "--gameDir":
        command[index] = str(target)
command[1:1] = ["--add-modules=jdk.random"]
(target / "eula.txt").write_text("eula=true\n", encoding="utf-8")
(target / "server.properties").write_text(
    "server-ip=127.0.0.1\nserver-port=0\nonline-mode=false\nlevel-name=world\nsnooper-enabled=false\n",
    encoding="utf-8")
(target / "command.json").write_text(json.dumps(command, indent=2), encoding="utf-8")
(target / "mods.sha256.json").write_text(json.dumps(mod_hashes, indent=2, ensure_ascii=False), encoding="utf-8")
(target / "versions.json").write_text(json.dumps(mod_versions, indent=2), encoding="utf-8")
if args.prepare_only:
    print("Prepared:", target)
    print("Expected tests:", test_count)
    sys.exit(0)
console = target / "console.log"
started = time.monotonic()
timed_out = False
with console.open("wb") as output:
    try:
        result = subprocess.run(command, cwd=target, stdout=output, stderr=subprocess.STDOUT, timeout=args.timeout)
        exit_code = result.returncode
    except subprocess.TimeoutExpired:
        timed_out = True
        exit_code = None
log = console.read_text(encoding="utf-8",errors="replace")
completed = re.findall(r"(\d+) GAME TESTS COMPLETE", log)
passed = re.findall(r"All (\d+) required tests passed", log)
debug_log = target / "logs/debug.log"
found_cores = set(re.findall(r"Found valid mod file (.+?) with \{codpattern\} mods - versions \{([^}\r\n]+)\}",
                             debug_log.read_text(encoding="utf-8", errors="replace") if debug_log.exists() else ""))
success = (not timed_out and exit_code == 0
           and completed == [str(test_count)] and passed == [str(test_count)]
           and found_cores == {(core.name, core_version)})
summary = {"success": success, "exitCode": exit_code, "timedOut": timed_out,
           "elapsedSeconds": round(time.monotonic() - started, 2), "expectedTests": test_count,
           "completedTests": completed, "passedRequiredTests": passed,
           "addonSha256": expected, "mods": mod_versions, "codpatternRange": core_range,
           "forgeCodPattern": sorted(found_cores), "console": str(console)}
summary["worldSource"] = str(world_source) if world_source else None
(target / "result.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
print("Java exit =", exit_code, "timeout =", timed_out)
for line in log.splitlines():
    if "GameTest" in line or "test" in line.lower() and ("passed" in line.lower() or "failed" in line.lower()):
        print(line.encode("ascii", errors="replace").decode())
print("Output:", console)
print("Result:", json.dumps(summary, ensure_ascii=True))
if not success:
    print(log[-6000:].encode("ascii", errors="replace").decode())
    sys.exit(1)
