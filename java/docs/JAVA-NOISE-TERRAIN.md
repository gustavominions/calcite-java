# Base noise terrain and local aquifers

`NoiseTerrain` fills fresh noise terrain before surface materials and
carvers, and computes the matching base columns. It supports all seven
built-in 26.4.1 noise settings. Nether, End, Caves and Floating Islands
use the global fluid picker. Overworld, Amplified and Large Biomes now
also use seeded local aquifer cells, preliminary surface levels, the
fluid and exclusion density fields, barrier pressure and the original
fluid post-processing order.

Detached chunks provide final block states for this phase, exact
`WORLD_SURFACE_WG` and `OCEAN_FLOOR_WG` heights, full section block palettes
and section-local fluid update offsets. Columns respect the clamped
generator bottom, which can differ from the level bottom. Aquifer grid
size and overflow diagnostics are checked before allocating; valid
far horizontal coordinates are evaluated rather than rejected by a
coordinate lookup. The port prioritizes results, not the native
simd/vector shortcut or optimized terrain scheduler.

This does not perform surface rules, carving, lighting, decoration,
structures or complete chunk lifecycle work. There is no default
listener change. The seven data graphs are derived from the verified base
pack; no official JAR or raw reference output is distributed.

All **83/83** sealed `terrain` cases matched the actual original
Calcite rig, the live Mojang reference and the published
goldens. This covered 98 successful chunk fills, 439
base columns, and 18 exact deterministic
arithmetic rejections. The ordered case-digest checksum is
`62a1b01379a119bbe8643d5daa8e7038e86073034f38d6cd75ed1949de3bae75`.

## Reproduce

From `java/`:

```sh
python3 tools/extract-climate-router.py --terrain VANILLA_SERVER_BUNDLE \
  src/main/resources/calcite/world/terrain-density-26.4.1.json.gz
./build.sh test
python3 tools/parity_inventory.py --upstream PINNED_UPSTREAM \
  --classes target/jdk-build/classes --native-adapter CALX_RIG \
  --native-receipt CALX_RIG_RECEIPT --probe terrain --native-probe terrain \
  --gate native-slice --report NOISE_TERRAIN_INVENTORY.json
python3 tools/reference/verify-noise-terrain.py \
  --upstream PINNED_UPSTREAM --native CALX_RIG --receipt CALX_RIG_RECEIPT \
  --vanilla VANILLA_RIG_WRAPPER --classes target/jdk-build/classes \
  --scratch SCRATCH_DIR --report NOISE_TERRAIN_REPORT.json
```

The additional verifier compares the framed result from Java, the
receipt-verified native Calcite release rig at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`, the original vanilla adapter
using official 26.4.1 classes, and the published golden digests.
Consult the upstream `oracle/vanilla-adapter/README.md` for its JVM
command. The fixed JDK tests include real aquifer marks and extreme
coordinates with both a valid far column and a controlled arithmetic
rejection.
