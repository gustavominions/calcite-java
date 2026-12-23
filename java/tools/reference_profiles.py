"""Fixed strict-math source and corpus profiles shared by the oracle tools."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess


VERSION = "26.4.1"
DEFAULT_REFERENCE = "baseline"
HERE = Path(__file__).resolve().parent
MANIFEST = HERE / "reference" / "26.4.1-strict-manifest.json"
PROFILES = {
    DEFAULT_REFERENCE: None,
    "faf2c24c": HERE / "reference" / "26.4.1-strict-faf2c24c-profile.json",
    "1644c95e": HERE / "reference" / "26.4.1-strict-1644c95e-profile.json",
    "1478e4db": HERE / "reference" / "26.4.1-strict-1478e4db-profile.json",
    "c431579e": HERE / "reference" / "26.4.1-strict-c431579e-profile.json",
    "6bfff64a": HERE / "reference" / "26.4.1-strict-6bfff64a-profile.json",
    "19e1adf0": HERE / "reference" / "26.4.1-strict-19e1adf0-profile.json",
    "c469ddf9": HERE / "reference" / "26.4.1-strict-c469ddf9-profile.json",
    "3184491e": HERE / "reference" / "26.4.1-strict-3184491e-profile.json",
    "1ff64c52": HERE / "reference" / "26.4.1-strict-1ff64c52-profile.json",
    "6dcf75e8": HERE / "reference" / "26.4.1-strict-6dcf75e8-profile.json",
}


def sha(data):
    return hashlib.sha256(data).hexdigest()


def require(ok, message):
    if not ok:
        raise ValueError(message)


def add_reference_argument(parser):
    parser.add_argument("--reference", choices=tuple(PROFILES), default=DEFAULT_REFERENCE,
                        help="Fixed source and corpus profile (default: %(default)s)")


def load_manifest(profile=DEFAULT_REFERENCE):
    require(profile in PROFILES, f"unknown reference profile: {profile}")
    raw = MANIFEST.read_bytes()
    identity = sha(raw)
    manifest = json.loads(raw)
    require(manifest["schema_version"] == 1 and manifest["game_version"] == VERSION
            and manifest["config"] == "strict-math", "unsupported reference manifest")
    path = PROFILES[profile]
    if path is not None:
        raw = path.read_bytes()
        pinned = json.loads(raw)
        require(pinned["schema_version"] == 1, "unsupported reference profile")
        require(pinned["corpus_manifest_sha256"] == identity,
                "reference profile corpus manifest differs")
        manifest["source_commit"] = pinned["source_commit"]
        if "calx_commit" in pinned:
            manifest["calx_commit"] = pinned["calx_commit"]
        identity = sha(raw)
    return manifest, identity


def validate_checkout(root, manifest):
    commit = subprocess.check_output(["git", "-C", root, "rev-parse", "HEAD"], text=True).strip()
    require(commit == manifest["source_commit"], f"expected {manifest['source_commit']}, got {commit}")
    return commit


def checked_file(root, path, expected):
    data = (root / path).read_bytes()
    require(sha(data) == expected, f"sealed reference file differs: {path}")
    return data


def load_reference(root, profile=DEFAULT_REFERENCE):
    manifest, identity = load_manifest(profile)
    validate_checkout(root, manifest)
    expected_set = {p.relative_to(root).as_posix() for p in (root / "expected" / VERSION).glob("*.json")}
    require(expected_set == manifest["reference_files"].keys(), "sealed reference file set changed")
    expected = {}
    quarantined = {}
    for rel, plan in sorted(manifest["reference_files"].items()):
        doc = json.loads(checked_file(root, rel, plan["sha256"]))
        stem = Path(rel).stem
        if "hashes" in doc:
            require(len(doc["hashes"]) == plan["cases"], f"incorrect denominator for {stem}")
            expected[stem] = doc
        elif stem == "quarantine":
            quarantined = doc.get("cases", {})
        else:
            raise ValueError(f"unknown reference document: {rel}")
    fixture_set = {p.relative_to(root).as_posix() for name in expected for p in (root / "cases" / name).glob("*.json")}
    require(fixture_set == manifest["fixture_files"].keys(), "sealed fixture file set changed")
    for rel, expected_hash in manifest["fixture_files"].items():
        checked_file(root, rel, expected_hash)
    require(sum(len(doc["hashes"]) for doc in expected.values()) == manifest["recorded_cases"], "incorrect denominator")
    return manifest, expected, quarantined, identity


def sealed_case_files(root, probe, fixture_files):
    folder = root / "cases" / probe
    files = {p.relative_to(root).as_posix() for p in folder.glob("*.json")}
    prefix = f"cases/{probe}/"
    sealed = {name for name in fixture_files if name.startswith(prefix)}
    require(files == sealed, f"sealed fixture file set changed: {probe}")
    return [(name, json.loads(checked_file(root, name, fixture_files[name]))) for name in sorted(sealed)]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    add_reference_argument(parser)
    args = parser.parse_args()
    manifest, _ = load_manifest(args.reference)
    print(manifest["source_commit"], manifest["calx_commit"])
