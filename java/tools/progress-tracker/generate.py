#!/usr/bin/env python3
"""Generate an offline dashboard from the sealed corpus manifest and documented snapshots."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess

HERE = Path(__file__).resolve().parent
MANIFEST = HERE.parent / "reference" / "26.4.1-strict-manifest.json"


def commit_activity(revision):
    """Count commits touching java/ after the measured revision, by commit date."""
    try:
        def git(*args):
            return subprocess.check_output(
                ["git", "-C", str(HERE), *args], text=True, stderr=subprocess.DEVNULL
            ).strip()
        head = git("rev-parse", "HEAD")
        dates = git("log", "--format=%cs", f"{revision}..{head}", "--", ":(top)java").splitlines()
        counts = {}
        for date in dates:
            counts[date] = counts.get(date, 0) + 1
        return {"head": head, "since": revision, "days": sorted(counts.items())}
    except (OSError, subprocess.CalledProcessError):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=HERE / "index.html")
    args = parser.parse_args()
    raw = MANIFEST.read_bytes()
    manifest = json.loads(raw)
    probes = {
        Path(name).stem: item["cases"]
        for name, item in manifest["reference_files"].items()
        if item["cases"] > 0
    }
    if sum(probes.values()) != manifest["recorded_cases"]:
        raise ValueError("Manifest case counts do not match the recorded denominator")
    snapshots = json.loads((HERE / "snapshots.json").read_text(encoding="utf-8"))
    for snap in snapshots["snapshots"]:
        for axis in ("original_calcite", "vanilla_goldens"):
            if sum(snap[axis].values()) != manifest["recorded_cases"]:
                raise ValueError("Snapshot totals do not match the sealed denominator")
        if snap["command_matches"] != probes["command_parse"]:
            raise ValueError("Unexpected command syntax count")
        if "unimplemented_breakdown" in snap and sum(n for _, n in snap["unimplemented_breakdown"]) != snap["original_calcite"]["java_unimplemented"]:
            raise ValueError("Unimplemented breakdown does not match snapshot")
    data = {
        "version": manifest["game_version"],
        "total": manifest["recorded_cases"],
        "probes": probes,
        "manifest_sha256": hashlib.sha256(raw).hexdigest(),
        "activity": commit_activity(snapshots["snapshots"][-1]["revision"]),
        **snapshots,
    }
    # Escape HTML-significant characters inside the script data block.
    payload = json.dumps(data, ensure_ascii=True).replace("<", "\\u003c").replace(">", "\\u003e").replace("&", "\\u0026")
    page = (HERE / "template.html").read_text(encoding="utf-8")
    page = page.replace("/* DASHBOARD_DATA */", payload)
    args.output.write_text(page, encoding="utf-8")
    print(args.output)


if __name__ == "__main__":
    main()
