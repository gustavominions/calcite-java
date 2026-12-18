#!/usr/bin/env python3
"""Extract the pinned abilities write from the original simple Play state handler."""
import argparse
from pathlib import Path
import subprocess

PIN = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pinned", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    network = subprocess.run(
        ["git", "-C", args.pinned, "show", f"{PIN}:src/server/network.calx"],
        check=True, capture_output=True, text=True).stdout
    owner = network.index("fn apply_simple_play_state(")
    case = network.index("PlayIn.PlayerAbilities(a) => {", owner)
    body = network[case:].splitlines()[1].strip()
    exact = "con.player.abilities.flying = a.flags & 2 != 0 and con.player.abilities.may_fly"
    if body != exact:
        raise ValueError("pinned native abilities handler is not the expected single write")
    source = (Path(__file__).resolve().parent / "FlightIngressNative.calx.txt").read_text()
    args.output.write_text(source + "\nfn apply_native(abilities: mut Abilities, a: ServerboundPlayerAbilities) {\n"
                           + "    " + body.replace("con.player.abilities", "abilities") + "\n}\n")


if __name__ == "__main__":
    main()
