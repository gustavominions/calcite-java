"""Regenerate the native callback signatures from the public C ABI header."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[3]
header = (root / "plugins/sdk/include/calcite_v1.h").read_text(encoding="utf-8")
table = header.split("typedef struct CalciteHostV1 {", 1)[1].split("} CalciteHostV1;", 1)[0]
rows = []
for name, params in re.findall(r"int32_t\s*\(\*(\w+)\)\(([^)]*)\);", table):
    fields = []
    for param in params.split(", "):
        match = re.fullmatch(r"(.+?)(\w+)", param.strip())
        if not match:
            raise ValueError(param)
        fields.append(match.group(1).strip().replace(" ", "") + ":" + match.group(2))
    if fields[:2] != ["void*:host", "uint64_t:ctx"]:
        raise ValueError(name)
    rows.append((name + " " + " ".join(fields[2:])).rstrip())
if len(rows) != 205:
    raise ValueError("Unexpected ABI function count")
out = Path(__file__).parent / "src/main/resources/calcite/plugin/native-v1-signatures.txt"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text("\n".join(rows) + "\n", encoding="utf-8")
