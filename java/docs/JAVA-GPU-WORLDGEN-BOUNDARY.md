# GPU world generation configuration boundary

Original Calcite D2619 (`src/server/config.calx`, `src/gpu/service.calx`,
`docs/decisions/D2619.md`) introduces calcite.properties
`gpu-worldgen=off|pregen|always`, with absent or unrecognized mode treated
as off, and `gpu-worldgen-device` (name substring, empty by default).
Java parses the same exact case-sensitive values and device text. A request
for pregen or always produces one startup notice that Java still generates
chunks on the CPU. Default/off/unrecognized values remain silent, as no
card was requested. No settings are rewritten.

This is configuration compatibility and explicit unavailable-backend fallback,
not a GPU acceleration implementation. The Java server does not start a GPU
helper, load OpenCL, accept external terrain values, or imply that a device has
been validated. Biomes, base fill, surface, carvers and all remaining worldgen
continue through the existing CPU path. The native GPU implementation still
requires program translation, actual device execution of the numerical
proof, two independent card results, initial and sampled CPU checks, nonblocking ticket ownership,
driver-process recovery, and shared fault verdict before adoption.
No speedup or GPU parity is claimed.


## Offline mathematical reference

Java now ports the CPU side of `src/gpu/proof.calx` as
`NativeWorldgenNumericProof`: 6,000 little-endian question rows and twelve
64-bit answer lanes per row. The fixed corpus reproduces the NaN payload
and sign convention from Calx `d41d6e119a66` release x86-64-v3's
`0a957126` source. Independently executed native questions and answers
(720,000 bytes) exactly match Java; the pinned SHA-256 values are
`98e9e30a749ea0e2f8f64abaeb776b6a0d2dd0fdcbe9ec0cdd0a9c1996f88110`
and `98fc58a18df181f5182cbf663f06d6caf102a3a7e5391ebad6e11df078e677ee`.
`NativeWorldgenNumericProofTest` also accepts the combined actual native
question/answer file as its one optional argument for bytewise comparison.
The reference does not change default generation or admit any external
terrain values or device results. No GPU driver, proof activation,
throughput, or fault-verdict claim follows from CPU equality.
