# One matched callback: Wasmtime/Calx vs Chicory/Java

This is **not** a comparison of the full server or of arbitrary Wasm workloads. Both hosts execute the exact same compiled fixture, with one global scope, zero granted capabilities and a 13-byte UTF-8 input. Both invoke the input, log and output host functions on every measured call, return an output and drain logs. The native harness uses the *original* Calcite HostBox, ABI dispatcher and WasmRuntime; the Java harness uses the optional endpoint. Both validate adapter semantics outside timing. The checksum (114/call) consumes the output's first byte, size, log count and return code; full output and log contents are independently checked before timing.

The implementations deliberately differ in admission/runtime guarantees. Native Wasmtime has upstream fuel and epoch monitoring, a full runtime and a different allocation model. The Java profile statically forbids loops and guest calls. Compilation, lifetime setup, teardown, I/O, tick scheduling and the other 190 ABI imports are not timed. A relative win on this shape says nothing about arbitrary plugins, total memory, GC or whole-server throughput.

## Reproduce on Linux x86-64

1. Build/install the main Java module and verify the optional module as described in its README.
2. In a disposable checkout of upstream commit `2246d8100a78d9ab7784a3907e5d95fb0e051c80`, copy `chicory_fixture_ab.calx` into `src/`. Build `calx build --release src/chicory_fixture_ab.calx -o reference-bench` (reference compiler: Calx `0.1.0-nightly.202612162121`).
3. Put the **exact** upstream `libwasmtime.so` beside `reference-bench`. Use [Wasmtime v48.0.11](https://github.com/bytecodealliance/wasmtime/releases/tag/v48.0.11), asset `wasmtime-v48.0.11-x86_64-linux-c-api.tar.xz`. Verify both archive and library against [the upstream pins](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/src/plugin/wasm_sidecar.calx) **before use**. The comparator re-checks the shared object's digest.
4. Decode `fixtures/echo.hex` into `echo.wasm` beside the native executable. For example, from the optional module: `python -c 'from pathlib import Path as P; import sys; P(sys.argv[1]).write_bytes(bytes.fromhex(P("fixtures/echo.hex").read_text()))' "$NATIVE_DIR/echo.wasm"`.
5. From the optional module root, run:

```sh
mvn dependency:build-classpath -Dmdep.outputFile="$PWD/target/bench-classpath.txt"
python3 bench/compare.py --forks 4 --native "$NATIVE_DIR/reference-bench" \
  --java "$JAVA_HOME/bin/java" --module-dir "$PWD" \
  --classpath "$PWD/target/classes:$PWD/target/test-classes:$(cat target/bench-classpath.txt)"
```

Each runtime gets four fresh processes, alternating order to limit first/second bias. One 10k-call warm-up is excluded per process; five 100k-call batches are retained. Compare medians *within* each process, then medians across processes. The raw batches and runtime metadata are in `example-epyc9v45.json`. Share the raw file and methodology rather than quoting a single fastest batch. This small shared-host sample is not a noninferiority test.
