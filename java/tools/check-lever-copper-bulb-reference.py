"""Verify these Calcite witness callback bodies against immutable pinned upstream sources."""
from pathlib import Path
import subprocess
import sys

upstream = Path(sys.argv[1])
pin = "2246d8100a78d9ab7784a3907e5d95fb0e051c80"
assert subprocess.check_output(["git", "-C", upstream, "rev-parse", "HEAD"], text=True).strip() == pin
witness = (Path(__file__).parent / "reference/saved_lever_copper_bulb_wire.calx").read_text()
use = (upstream / "src/world/block_use.calx").read_text()
sources = (upstream / "src/world/sources.calx").read_text()
updates = (upstream / "src/world/block_updates.calx").read_text()
branch = use.split('    } else if kind == "LeverBlock" {\n', 1)[1].split(
    '    } else if kind == "LightBlock" {', 1)[0].rstrip()
notices = sources.split("pub fn attached_neighbours_with_notice<", 1)[1].split("\n", 1)[1].split("\n}\n", 1)[0]
bulb = updates.split("fn copper_bulb_check_with_notice<", 1)[1].split("\n", 1)[1].split("\n}\n", 1)[0]
actual_branch = witness.split("// BEGIN EXACT PINNED LEVER BRANCH", 1)[1].split("\n", 2)[2].split("\n}\n", 1)[0]
actual_notices = witness.split("// BEGIN EXACT PINNED ATTACHED NOTICES", 1)[1].split(
    "    let notify = 0\n", 1)[1].split("\n}\n", 1)[0]
actual_bulb = witness.split("// BEGIN EXACT PINNED COPPER BULB BODY", 1)[1].split("\n", 2)[2].split("\n}\n", 1)[0]
assert (branch, notices, bulb) == (actual_branch, actual_notices, actual_bulb), "witness diverges from pinned bodies"
print("Pinned lever, attached notice and copper bulb bodies match exactly")
