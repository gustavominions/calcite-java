# Noise terrain surface materials

The surface phase consumes the exact pre-surface blocks and fluids from
`NoiseTerrain`. It evaluates the 26.4.1 material graphs for the seven
built-in noise settings. The same interpreter handles inline rules and
registry references, including seeded material noise, stone depth,
vertical anchors, water, slope, preliminary surface and block biomes.

The implementation includes terracotta bands, copper and iron ore
density masks, biome temperatures, eroded badlands pillars and frozen
ocean icebergs. It rebuilds both generation heightmaps and preserves
per-section fluid update order. Completely air sections read canonical
air; explicit cave air is preserved in sections with non-air blocks.

## Explicit local setup

The Java port does **not** distribute Mojang's materials or a generated
material export. Generate the export locally from the pinned 26.4.1
bundle and keep it outside the repository. The oracle does not advertise
`surface` until given that export explicitly. It checks the bounded gzip
file and its exact SHA-256 before decompression, then verifies the
expanded content before parsing it:

- Gzip file: `3b1e7dd617ecdbdc98d708afaa17fe57fc1de03fef321c8f1018d3543027f65b`
- Decoded content: `3d4161bab2aba6ce292df131282236dbf0c9d20c20a83a81a5d0adcdb9579bdd`

This phase does not run carvers, decorate, light or schedule a generated
chunk. It does not alter the default listener.

## Verify

From `java/`:

```sh
python3 tools/extract-surface-materials.py VANILLA_SERVER_BUNDLE /absolute/path/surface.json.gz
CALCITE_TEST_SURFACE_ASSETS=/absolute/path/surface.json.gz ./build.sh test
python3 tools/parity_inventory.py --upstream PINNED_UPSTREAM \
  --classes target/jdk-build/classes --native-adapter CALX_RIG \
  --native-receipt CALX_RIG_RECEIPT --surface-assets /absolute/path/surface.json.gz \
  --probe surface --native-probe surface --gate native-slice --report SURFACE_INVENTORY.json
python3 tools/reference/verify-surface-materials.py \
  --upstream PINNED_UPSTREAM --native CALX_RIG --receipt CALX_RIG_RECEIPT \
  --vanilla VANILLA_RIG_WRAPPER --classes target/jdk-build/classes \
  --surface-assets /absolute/path/surface.json.gz --scratch SCRATCH_DIR --report SURFACE_REPORT.json
```

With the verified local export, all **246/246** sealed `surface` fixtures
matched the published golden hashes and both independent original
references: 405 generated chunks, 31 codec rejections and 5 compilation
or coordinate-boundary rejections. The ordered case-digest checksum is
`6af128d2a6b58d205baa9ab77338e43f9b6466072c53bd384a55fb22fc5e9310`.
No corner memoization is included in the Java port. The standalone
test also uses five separately authored synthetic inputs compared to
both references; without the asset, it runs the no-advertisement and
corrupt-file tests and skips generation.

The upstream source is pinned to
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. See
`oracle/vanilla-adapter/README.md` in that checkout for its original
Java launcher and JVM flags.
