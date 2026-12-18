# Real, fixed Wasm ABI negotiation fixture

This is a comparison of the existing bounded Chicory fixture profile with
the original precompiled path, not a shortcut for enabling a plugin. The
fixture source is [abi-negotiation.wat](../abi-negotiation.wat). The 223
compiled bytes are stored in [abi-negotiation.hex](../abi-negotiation.hex)
and embedded verbatim in the native test. The bytecode SHA-256 is
`3575b9f532c0daa29b2147f5d7dca64b4fc629f193c500388e626e246a8b95cf`.
The test changes exactly three checked bytes of the i32 marker constant
across four fixed cases. The only two imports read the host ABI version
and set detached output; the guest uses one fixed page, integer instructions
and no unload export, ambient capabilities, clocks, or network or file APIs.

1. Use upstream at `2246d8100a78d9ab7784a3907e5d95fb0e051c80` and Calx
   `0.1.0-nightly.202612162121`. Copy
   `wasm_abi_negotiation_reference.calx` into that checkout's `src/`.
2. Put the upstream-pinned Wasmtime 48.0.11 C API library at
   `./libwasmtime.so` and verify it and its archive against the
   [upstream SHA-256 pins](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/src/plugin/wasm_sidecar.calx).
   Downloads are disabled in the executable. Use the linux-x64 pin
   for this recipe.
3. From the upstream root run
   `calx build --release src/wasm_abi_negotiation_reference.calx -o /tmp/wasm-abi-negotiation`
   and `/tmp/wasm-abi-negotiation > /tmp/wasm-negotiation.calx.txt`.
   The test opens the pinned sidecar, compiles only the embedded fixture,
   and calls the real `WasmRuntime.load_compiled` and lifecycle methods
   with a mock host for the two imports and zero capabilities.
4. From the Java port root run `mvn install`. Change to
   `optional/chicory`, run `mvn verify` (already runs this fixture),
   then `mvn dependency:build-classpath -Dmdep.outputFile=/tmp/calcite-deps.txt`.
   Compare just the fixture output:

```sh
java -ea -cp "target/classes:target/test-classes:$(cat /tmp/calcite-deps.txt)" \
  calcite.plugin.wasm.ChicoryAbiNegotiationFixture > /tmp/wasm-negotiation.java.txt
diff -u /tmp/wasm-negotiation.calx.txt /tmp/wasm-negotiation.java.txt
```

Both execute the same Wasm: guest markers with major 1 and minors 0, 1 or 65535 are
accepted by major only, while 2.1 is refused. The host still reports its
own 1.1 bytes (`01 00 01 00`) for all accepted variants, the regular call
returns 19, and unload with no export returns success. These are
fixture observations, not a claim of general Wasm, plugin or sandbox
compatibility. No default loading, listener, or additional host imports
or instructions are enabled.
