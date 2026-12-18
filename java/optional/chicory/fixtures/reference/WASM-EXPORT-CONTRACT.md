# Pinned WebAssembly export metadata contract

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`wasm_export_contract_reference.calx` into that checkout's `src/`:

```sh
calx build --release src/wasm_export_contract_reference.calx -o /tmp/wasm-export-contract
/tmp/wasm-export-contract > /tmp/wasm-export.calx.txt
# From this Java checkout, after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1WasmExportPreviewTest > /tmp/wasm-export.java.txt
diff -u /tmp/wasm-export.calx.txt /tmp/wasm-export.java.txt
```

The native executable uses the actual generated `plugin.wasm_v1.wasm_exports`
and `valkinds` table and the pinned `ABI_MAJOR`, `ABI_MINOR` and `ABI_VERSION`
constants. The synthetic marker cases project the predicate in
`WasmRuntime.load_compiled`: use the upper 16 bits of the returned i32 as
an unsigned ABI major and do not reject a different minor. This neither
calls the marker nor obtains it from a manifest.

The Java-only descriptor lookup cases follow `WasmInstance.build` and
`Api.export_func` / `Api.export_memory`. Fixed lookup order is the
ABI marker, load, optional unload and call. A required symbol that's a
nonfunction counts as missing. A nonfunction at the optional unload
symbol is treated as absent; a function there with a wrong signature
is rejected. Unlike the deliberately narrower Chicory fixture profile,
the original lookup does not require an exported `memory`. Here its
availability is reported separately, with no size or bounds claim.

This fixture validates no engine or compiled module behavior. The Java
preview accepts caller-supplied, already decoded facts; it cannot
authenticate them, check section or instruction validity, inspect
memory, install imports or grants, or run guest code. Nothing in the
existing optional engine profile, default plugin loading or runtime
is changed.
