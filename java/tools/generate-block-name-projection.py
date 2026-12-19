"""Extract the block-name projection of the pinned Calcite legacy state table."""
from pathlib import Path
import json
import re

root = Path(__file__).resolve().parents[2]
source = (root / "src/datafix/legacy_tables.calx").read_text(encoding="utf-8")
# The first closing bracket may occur inside a quoted block state.
body = source.split("pub fn block_states() -> List<String> {", 1)[1].split("\n}", 1)[0]
states = [json.loads(s) for s in re.findall(r'"(?:[^"\\]|\\.)*"', body)]
if len(states) != 4096:
    raise ValueError(f"unexpected legacy state table size: {len(states)}")
lines = ["# Calcite MIT legacy_tables.calx block_states; index starts each name run."]
previous = None
for index, state in enumerate(states):
    name = state.split("[", 1)[0] if state else "minecraft:air"
    if name != previous:
        lines.append(f"{index}\t{name}")
        previous = name
target = root / "java/src/main/resources/calcite/oracle/legacy-predicate-block-ids.tsv"
target.write_text("\n".join(lines) + "\n", encoding="utf-8")
