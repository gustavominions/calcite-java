# Pinned WebAssembly directory import reader

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`wasm_imports_reference.calx` into that checkout's `src/` and compare:

```sh
calx build --release src/wasm_imports_reference.calx -o /tmp/wasm-imports-reference
/tmp/wasm-imports-reference > /tmp/wasm-imports.calx.txt
# From this Java checkout, after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1WasmImportsTest > /tmp/wasm-imports.java.txt
diff -u /tmp/wasm-imports.calx.txt /tmp/wasm-imports.java.txt
```

The native reference calls the original `plugin.wasm_imports.wasm_imports`
directly. The inert vectors exercise ordered imports of all five kinds,
duplicate records in one import section, well-formed UTF-8, width-valid
padded LEB128, and the exact import-count and byte-count name limits.
They also compare original error wording for malformed headers,
section bounds and duplicates, integer widths, invalid UTF-8, import
descriptors, and leftover import bytes. Java adds structured failure
reasons, byte offsets, immutable results, and a total input limit of
128 MiB matching the original directory's upload ceiling. This final
input limit belongs to the directory, not the native reader in isolation.

This is a metadata comparison, not a WebAssembly validator. Like the
original reader, Java skips non-import section contents without looking
up type indices, checking section order or verifying instructions,
export signatures, import availability or declared capabilities. The
success vectors are not necessarily executable modules. No artifact is
opened, no engine is configured, and nothing is instantiated or run as
a guest. Names and diagnostics are raw caller data, not display-safe text.
