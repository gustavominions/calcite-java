#!/usr/bin/env python3
"""Generate the stock legacy solidity/isAir mask used by native surface_of."""
import base64
import gzip
import hashlib
import importlib.util
import pathlib
import sys

repo = pathlib.Path(sys.argv[1])
sys.dont_write_bytecode = True
tool = pathlib.Path(__file__).resolve().parents[1] / "extract-feature-facts.py"
spec = importlib.util.spec_from_file_location("feature_facts", tool)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
facts = module.checked(repo / "src/world/block_facts.calx", module.FACT)
flags = module.checked(repo / "src/world/block_flags.calx", module.FLAG)
rows = bytes((a & 1) | ((b & 1) << 1)
             for a, b in zip(module.table(facts, "state_facts"), module.table(flags, "state_flags")))
assert len(rows) == module.COUNT
output = pathlib.Path(sys.argv[2])
output.write_bytes(base64.b64encode(gzip.compress(rows, mtime=0)) + b"\n")
print(hashlib.sha256(rows).hexdigest(), len(rows))
