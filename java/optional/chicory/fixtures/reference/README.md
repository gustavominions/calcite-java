# Verify the target map against upstream

Use a disposable checkout of [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80). The reference uses the unchanged original ABI dispatcher, HostBox and Wasmtime lifecycle. It compares the same fixed core vectors and runs the exact Wasm binary used by the Java test. No new engine or dependencies are vendored.

1. Install Calx `v0.1.0-nightly.202612162121`. Copy `scratch_target_reference.calx` into the original checkout's `src/` and run `calx build --release src/scratch_target_reference.calx -o scratch-reference` from the original checkout's root.
2. Place `libwasmtime.so` from the upstream-pinned Wasmtime 48.0.11 C API archive in that root. Verify both files against [the upstream SHA-256 pins](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/src/plugin/wasm_sidecar.calx).
3. Decode the Java fixture's `fixtures/scratch-target.hex` into `scratch-target.wasm` beside the binary. From the original root: `python3 -c 'from pathlib import Path as P; import sys; P("scratch-target.wasm").write_bytes(bytes.fromhex(P(sys.argv[1]).read_text()))' /path/to/optional/chicory/fixtures/scratch-target.hex`.
4. Run `./scratch-reference`. It reports the two verified parity cases separately: fixed dispatcher vectors (including refused pointers and handles) and the actual guest lifecycle.
