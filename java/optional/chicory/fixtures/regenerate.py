"""Optional authoring tool; pip install wasmtime==36.0.0. No execution of guest code here."""
from pathlib import Path
from importlib.metadata import version
from wasmtime import wat2wasm

if version("wasmtime") != "36.0.0":
    raise SystemExit("reference compiler: wasmtime Python 36.0.0")
root = Path(__file__).resolve().parent
for fixture in sorted(root.glob("*.wat")):
    encoded = wat2wasm(fixture.read_text(encoding="utf-8")).hex()
    fixture.with_suffix(".hex").write_text(
        "\n".join(encoded[i:i + 80] for i in range(0, len(encoded), 80)) + "\n", encoding="ascii")
