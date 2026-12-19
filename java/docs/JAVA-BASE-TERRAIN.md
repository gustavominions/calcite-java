# Base noise terrain without local aquifers

The current material selection uses netherrack for Nether density and end stone
for End density. The historical comparison below predates this correction.

This is the earlier four-setting checkpoint. See the [current seven-setting terrain probe](JAVA-NOISE-TERRAIN.md) for aquifers and the complete replay.

`NoiseTerrain` fills detached fresh chunks and base columns for the four
pinned 26.4.1 settings with no local aquifer: Nether, End, Caves and
Floating Islands. It uses the actual final-density field, the vanilla
fallback fluid level (including the deep lava boundary), the default
stone for positive density, and both generation heightmaps. A chunk
exposes packed block palettes in true Y/Z/X order. A standalone column
has the clamped generator bottom; an empty chunk has level-bottom
heightmaps. No post-processing marks are emitted by a disabled aquifer.

The native Calcite rig and the independent original vanilla adapter
matched all **21 of 83** sealed `terrain` cases in this subset: **26
chunk fills and 249 base columns**. Vanilla results also agreed with the
published case hashes. The combined SHA-256 of the raw outputs is
`8c0d61822e9aa84f849297d64f5d1c992d38462cc4d91c9da7b5a0b61ce49dbb`.
The JDK test includes the four independently verified origin chunks
with expanded block states, both heightmaps and real section palettes.

This is only the phase before surface material replacement, carvers,
structures, lighting or decoration. The 62 Overworld-family cases need
the local aquifer, which is not simulated in this stage. The framed
`terrain` probe and default listener are not enabled by this patch.

## Reproduce

With the pinned upstream checkout
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`, receipt-verified native
rig, official 26.4.1 vanilla adapter, and JDK 21 for the port:

```sh
./build.sh test
python3 tools/reference/verify-base-terrain.py \
  --upstream PINNED_UPSTREAM --native CALX_RIG --receipt CALX_RIG_RECEIPT \
  --vanilla VANILLA_RIG_WRAPPER --classes target/jdk-build/classes \
  --scratch SCRATCH_DIR --report BASE_TERRAIN_REPORT.json
```

The vanilla wrapper should run the original framed adapter using the
official Mojang bundle as described in the upstream
`oracle/vanilla-adapter/README.md`. No game files or raw outputs are
included here.
