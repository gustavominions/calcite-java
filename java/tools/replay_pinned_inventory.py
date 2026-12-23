#!/usr/bin/env python3
"""Run a receipt-bound shard of the strict Calx inventory, or assemble one host's shards."""

import argparse
import hashlib
import json
import platform
from pathlib import Path
import re
import subprocess
import sys
import zipfile

sys.dont_write_bytecode = True
from parity_inventory import FEATURE_SHARD, feature_shard_cases
from reference_profiles import PROFILES, load_reference, require

HERE = Path(__file__).resolve().parent
REF = "faf2c24c"
ASSETS = {
    "--registry-snapshot": ("registry-wire-779.bin", "23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1"),
    "--surface-assets": ("surface.gz", "3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b"),
    "--carver-assets": ("carver.gz", "8f9bb1d5b39ffc1355b2072b5733c6209e0d1666cb61928a0b7a3eb6369b5c8e"),
    "--structure-assets": ("structures.gz", "216f0bb8545af54ca8d950d7f5c25e674068b326492007ae2030ec2955e73fb1"),
    "--features-stock-slice": ("features.gz", "7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4"),
}
FLAGS = (
    "--experimental-command-parse", "--experimental-block-entity", "--experimental-world-folder",
    "--items-stock-slice", "--text-literal-slice", "--text-calx-utf8", "--packs-directory-slice",
    *("--density-" + name + "-slice" for name in (
        "direct", "unary", "arithmetic", "rounding", "power", "selector", "noise", "blended", "extended")),
    *("--datafix-" + name + "-slice" for name in (
        "saved", "flat-worldgen", "structure-palette", "progress", "legacy-progress",
        "scoreboard", "legacy-worldgen", "noise-worldgen", "map-data")),
    "--filefix-post-layout-slice", "--filefix-split-level-slice", "--filefix-legacy-level-slice",
)
SHARDS = ("ordinary", "structures", "features")
STRUCTURE_SESSION_SIZE = 8
DENOMINATOR = 85976
EXPECTED_EXCLUDED = {"linux": 385, "windows": 420}


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def class_paths(classes):
    require(classes.is_dir(), "compiled classes directory is missing")
    for path in sorted(classes.rglob("*"), key=lambda p: p.relative_to(classes).as_posix()):
        require(not path.is_symlink(), "class tree may not contain links")
        if path.is_file():
            yield path.relative_to(classes).as_posix(), path


def tree_digest(entries):
    return hashlib.sha256(json.dumps(entries).encode()).hexdigest()


def archive_classes(classes, output):
    """Package only compiled project code and byte-identical tracked resources."""
    root = HERE.parents[1]
    head = subprocess.check_output(["git", "-C", str(root), "rev-parse", "HEAD"], text=True).strip()
    require(re.fullmatch(r"[a-f0-9]{40}", head), "cannot bind classes to a git revision")
    subprocess.run(["git", "-C", str(root), "diff", "--quiet", "HEAD", "--", "java/src/main"], check=True)
    resources = root / "java/src/main/resources"
    tracked = subprocess.check_output(
        ["git", "-C", str(root), "ls-files", "-z", "java/src/main/resources"], text=True).split("\0")
    resources_by_name = {(root / p).relative_to(resources).as_posix(): root / p for p in tracked if p}
    entries = []
    output.mkdir(parents=True, exist_ok=True)
    archive = output / "classes.zip"
    with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as out:
        for name, p in class_paths(classes):
            data = p.read_bytes()
            require(not name.lower().endswith((".jar", ".zip")), f"external archives not allowed in classes: {name}")
            if name.endswith(".class"):
                require(data.startswith(bytes.fromhex("cafebabe")), f"invalid class file {name}")
            else:
                origin = resources_by_name.get(name)
                require(origin is not None and not origin.is_symlink() and origin.read_bytes() == data,
                        f"compiled resource differs from public source: {name}")
            entries.append((name, hashlib.sha256(data).hexdigest()))
            item = zipfile.ZipInfo("classes/" + name)
            item.compress_type = zipfile.ZIP_DEFLATED
            out.writestr(item, data)
    require(len(entries) >= 2 and any(name == "calcite/oracle/Main.class" for name, _ in entries),
            "missing compiled oracle")
    meta = {"source_commit": head, "java_tree_sha256": tree_digest(entries), "archive_sha256": sha(archive)}
    (output / "java-build.json").write_text(json.dumps(meta, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(meta), flush=True)


def verify_classes(classes, metadata):
    meta = json.loads(metadata.read_text(encoding="utf-8"))
    require(re.fullmatch(r"[a-f0-9]{40}", meta["source_commit"]), "missing compiled source revision")
    head = subprocess.check_output(["git", "-C", str(HERE.parents[1]), "rev-parse", "HEAD"], text=True).strip()
    require(meta["source_commit"] == head, "compiled artifact belongs to another Java revision")
    require(tree_digest([(name, sha(path)) for name, path in class_paths(classes)]) == meta["java_tree_sha256"],
            "compiled class tree differs from the recorded portable artifact")


def replay(a, expected, manifest):
    selected = {"features"} if a.shard == "features" else {"structures"} if a.shard == "structures" else set(expected) - {"features", "structures"}
    require(len(expected) == 40 and all(probe in expected for probe in SHARDS if probe != "ordinary"),
            "unexpected sealed probe inventory")
    require(a.java and a.classes and a.assets and a.native_adapter and a.native_receipt,
            "replay requires Java, classes, assets, native adapter and receipt")
    name = a.shard
    if a.shard_index is not None:
        shard = {"index": a.shard_index, "count": a.shard_count}
        feature_shard_cases(expected, shard)
        name = f"features-{a.shard_index}"
    if a.java_build:
        verify_classes(a.classes, a.java_build)
    bundle = a.upstream / manifest["optional_game_data"]["path"]
    require(sha(bundle) == manifest["optional_game_data"]["sha256"], "official game bundle differs")
    cmd = [sys.executable, str(HERE / "parity_inventory.py"), "--reference", a.reference,
           "--upstream", str(a.upstream.resolve()), "--java", str(a.java.resolve()),
           "--classes", str(a.classes.resolve()), "--vanilla-bundle", str(bundle.resolve()),
           "--native-adapter", str(a.native_adapter.resolve()), "--native-receipt", str(a.native_receipt.resolve()),
           "--record-replay-inputs", "--progress", "--gate", "observe",
           "--report", str((a.output / f"{name}.json").resolve()), *FLAGS]
    for flag, (name, want) in ASSETS.items():
        path = a.assets / name
        got = sha(path)
        require(got == want, f"local pinned asset digest differs: {name} ({got}, expected {want})")
        cmd.extend((flag, str(path.resolve())))
    if a.java_no_perfdata:
        cmd.append("--java-no-perfdata")
    if a.shard == "structures":
        cmd.extend(("--cases-per-session", str(STRUCTURE_SESSION_SIZE)))
    if a.shard_index is not None:
        cmd.extend(("--shard-index", str(a.shard_index), "--shard-count", str(a.shard_count)))
    for name in sorted(selected):
        cmd.extend(("--probe", name))
    return subprocess.run(cmd).returncode


def merge_host(a):
    names = SHARDS
    if a.shard_count is not None:
        names = (*SHARDS[:-1], *(f"features-{index}" for index in range(a.shard_count)))
        for index, name in enumerate(names[len(SHARDS) - 1:]):
            with (a.output / f"{name}.json").open(encoding="utf-8") as src:
                shard = json.load(src).get(FEATURE_SHARD)
            require(shard == {"index": index, "count": a.shard_count}, f"{name}: feature case shard metadata differs")
    inputs = [str((a.output / f"{name}.json").resolve()) for name in names]
    output = a.output / "inventory.json"
    raw = subprocess.check_output([sys.executable, str(HERE / "merge_parity_inventory.py"),
                                   "--reference", a.reference, "--upstream", str(a.upstream.resolve()),
                                   "--single-platform-inventory", "--gate", "observe", *inputs])
    report = json.loads(raw)
    host = a.host or platform.system().lower()
    require(report["replay_inputs"]["system"] == host and report["native_build_receipt_verified"],
            "a host observation requires that host's verified native receipt")
    with output.open("xb") as f:
        f.write(raw)
    native = report["axes"]["original_calcite"]["totals"]
    vanilla = report["axes"]["vanilla_goldens"]["totals"]
    print(json.dumps({"host": host, "original_calcite": native, "vanilla_goldens": vanilla,
                      "server_parity_claim": False}, indent=2))
    excluded = EXPECTED_EXCLUDED[host]
    return 0 if native == {"match": DENOMINATOR - excluded, "platform_excluded": excluded} else 1


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("shard", choices=(*SHARDS, "merge", "archive"))
    p.add_argument("--reference", choices=tuple(PROFILES), default=REF,
                   help="Pinned source and corpus profile (default: faf2c24c)")
    p.add_argument("--upstream", type=Path)
    p.add_argument("--classes", type=Path)
    p.add_argument("--assets", type=Path)
    p.add_argument("--java", type=Path)
    p.add_argument("--java-no-perfdata", action="store_true", help="Disable JVM shared perfdata files in concurrent binary adapters")
    p.add_argument("--java-build", type=Path)
    p.add_argument("--native-adapter", type=Path)
    p.add_argument("--native-receipt", type=Path)
    p.add_argument("--shard-count", type=int, help="Number of disjoint feature case shards to run or merge")
    p.add_argument("--shard-index", type=int, help="Zero-based index for the features replay")
    p.add_argument("--host", choices=EXPECTED_EXCLUDED, help="Validate a complete inventory for this host (merge only)")
    p.add_argument("--output", type=Path, required=True)
    a = p.parse_args()
    try:
        require(platform.system().lower() in EXPECTED_EXCLUDED, "run on native Linux or Windows")
        require(a.host is None or a.shard == "merge", "--host is for merging only")
        if a.shard == "features":
            require((a.shard_index is None) == (a.shard_count is None), "features sharding takes both --shard-index and --shard-count")
        else:
            require(a.shard_index is None and (a.shard_count is None or a.shard == "merge"),
                    "only features replay and merge accept case sharding")

        if a.shard == "archive":
            require(a.classes is not None, "archive requires a compiled classes directory")
            archive_classes(a.classes, a.output)
            return 0
        require(a.upstream is not None, "an exact pinned upstream checkout is required")
        a.output.mkdir(parents=True, exist_ok=True)
        manifest, expected, _, _ = load_reference(a.upstream, a.reference)
        require(manifest["recorded_cases"] == DENOMINATOR, "sealed denominator differs")
        if a.shard == "merge":
            if a.shard_count is not None:
                feature_shard_cases(expected, {"index": 0, "count": a.shard_count})
            return merge_host(a)
        return replay(a, expected, manifest)
    except (KeyError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        print(f"pinned inventory error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
