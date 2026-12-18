# Original-host check: chunk lookup and region ownership

Copy `region_chunk_reference.calx` to `src/` in a disposable checkout of [Calcite 2246d810](https://github.com/ellipog/calcite/tree/2246d8100a78d9ab7784a3907e5d95fb0e051c80).
Build with Calx `v0.1.0-nightly.202612162121` and run:

```sh
calx build --release src/region_chunk_reference.calx -o region-chunk-reference
./region-chunk-reference
```

The fixture binds the actual original `Owners`, `HostBox`, `ServiceHost` and dispatcher to an in-memory world view. It checks the same lookup/refusal codes, little-endian chunk handles and read flow as the Java test, then swaps anchors and shows that handles keep referring to the same chunks while regional authority changes. It loads no executable plugin, does not open region files or start a server, and makes no replay or production-engine parity claims.
