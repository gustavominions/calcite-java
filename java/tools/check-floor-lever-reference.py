"""Verify independent lever behavior fragments against the immutable original Calcite source."""
from pathlib import Path
import subprocess
import sys

root = Path(sys.argv[1])
assert subprocess.check_output(["git", "-C", root, "rev-parse", "HEAD"], text=True).strip() == \
    "2246d8100a78d9ab7784a3907e5d95fb0e051c80", "unexpected upstream pin"
use = (root / "src/world/block_use.calx").read_text()
sources = (root / "src/world/sources.calx").read_text()
witness = (Path(__file__).parent / "reference/saved_floor_lever_wire.calx").read_text()
branch = use.split('    } else if kind == "LeverBlock" {\n', 1)[1].split(
    '    } else if kind == "LightBlock" {', 1)[0].rstrip()
expected_notice = sources.split("pub fn attached_neighbours_with_notice<", 1)[1].split(
    "\n", 1)[1].split("\n}\n", 1)[0].rstrip()
actual = witness.split("// BEGIN EXACT PINNED LEVER BRANCH", 1)[1].split(
    "\n", 2)[2].split("\n}\n", 1)[0].rstrip()
actual_notice = witness.split("// BEGIN EXACT PINNED ATTACHED NOTICES", 1)[1].split(
    "    let notify = 0\n", 1)[1].split("\n}\n", 1)[0].rstrip()
assert (branch, expected_notice) == (actual, actual_notice), "original behavior fragment changed"
print("Pinned lever and attached-notice bodies match exactly")
