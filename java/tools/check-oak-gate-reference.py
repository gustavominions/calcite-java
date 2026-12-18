"""Verify the two behavior fragments came verbatim from the pinned original checkout."""
from pathlib import Path
import subprocess
import sys

original = Path(sys.argv[1])
assert subprocess.check_output(["git", "-C", original, "rev-parse", "HEAD"], text=True).strip() == \
    "2246d8100a78d9ab7784a3907e5d95fb0e051c80", "wrong Calcite pin"
source = (original / "src/world/block_use.calx").read_text()
witness = (Path(__file__).parent / "reference/saved_oak_gate_wire.calx").read_text()
branch = source.split('    } else if kind == "FenceGateBlock" {\n', 1)[1].split(
    '    } else if kind == "FlowerPotBlock" {', 1)[0]
target = witness.split("// BEGIN EXACT PINNED GATE BRANCH", 1)[1].split(
    "    let block = f.block(state)\n", 1)[1].split("\n}\n// END EXACT", 1)[0] + "\n"
sound = source.split("fn swing_sound<", 1)[1].split("\n", 1)[1].split("\n}\n", 1)[0]
copied = witness.split("// BEGIN EXACT PINNED SWING SOUND BODY", 1)[1].split("\n", 2)[2].split(
    "\n}\n// END EXACT", 1)[0]
assert target == branch, "original gate branch changed"
assert copied == sound, "original gate sound body changed"
print("Pinned gate branch and observer-sound body match verbatim")
