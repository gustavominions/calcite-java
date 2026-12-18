#!/usr/bin/env python3
"""Generate a detached client-information fixture against an unchanged pinned source checkout."""
import argparse
from pathlib import Path
import subprocess

PIN = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pinned", type=Path)
    parser.add_argument("output", type=Path)
    opts = parser.parse_args()
    result = subprocess.run(
        ["git", "-C", opts.pinned, "show", f"{PIN}:src/server/network.calx"],
        check=True, capture_output=True, text=True)
    network = result.stdout
    signatures = (
        "fn update_options(data: mut EntityData, information: ClientInformation)",
        "fn clamp(v: i32, lo: i32, hi: i32)",
    )
    here = Path(__file__).resolve().parent
    base = (here / "ClientInformationNative.calx.txt").read_text()
    for signature in signatures:
        prefix = network.index(signature)
        end = network.index("\n}\n", prefix) + len("\n}\n")
        base += "\n" + network[prefix:end]
    opts.output.write_text(base)



if __name__ == "__main__":
    main()
