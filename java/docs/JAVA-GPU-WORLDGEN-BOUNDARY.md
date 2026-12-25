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
requires program translation, double-precision proof, two independent
card results, initial and sampled CPU checks, nonblocking ticket ownership,
driver-process recovery, and shared fault verdict before adoption.
No speedup or GPU parity is claimed.
