# Detached placed-feature slice

This module holds a bounded nine-chunk generation region, the explicit placement-modifier chain, and the implemented block-state providers and configured features. It uses the verified surface and carver exports to build the base terrain. The stock unstructured path sorts the source biomes’ registered features, derives per-step global seed positions, and restricts execution to the sampled chunk neighborhood. Only implemented configured feature types are supported. It does not register a complete features oracle, perform structured or mixed-biome shared decoration, or write a live world.

Use the exact pinned Calcite checkout and a local verified 26.4.1 server bundle to derive the local fact and feature graph file. None of these generated files belongs in version control.

```sh
python3 java/tools/extract-feature-facts.py /path/to/pinned/calcite /path/to/server-26.4.1.jar /tmp/calcite-feature-facts.gz
CALCITE_TEST_FEATURE_FACTS=/tmp/calcite-feature-facts.gz \
CALCITE_TEST_SURFACE_ASSETS=/tmp/calcite-surface-materials.json.gz \
CALCITE_TEST_CARVER_ASSETS=/tmp/calcite-carvers.json.gz java/build.sh test
```

The asset loader verifies the compressed SHA-256 before inflating, checks the payload digest, and imposes a 1 MiB limit on both representations. The compressed v9 digest is `7a35cb49b25da20239b9e54be7543bdf9cd90c3071ed205f8654cc082690bfe4`. Portable tests check ordering and cycles. The opt-in region regressions replay authored weighted and filtered placement, cold-surface placement (ice, snow, and snowy grass), and a stock Void platform (255 stone blocks and one cobblestone) against digests independently matched with pinned Calcite and official 26.4.1. They never read a saved world or launch the listener.

The End slice also handles chorus growth, gateway markers and exit data, active/inactive podiums, and registered or explicitly configured obsidian spikes with crystals. UUID noise is retained internally and masked only in the comparator serialization, as in the original probes. All seven sealed stock End cases were replayed against Calcite and freshly run official 26.4.1.

The Nether slice handles authenticated flammability and survival facts, single-neighbor glowstone spread, delta rims, replacement blobs, stepped basalt columns, projected caps, and both crimson and warped huge-fungus placement. The seven sealed stock Nether cases (the fixed biomes and mixed origin/far) all match pinned Calcite and freshly run official 26.4.1.

Detached Overworld machinery includes lake carving and barriers, fully occluded underwater magma placement, glow lichen and sculk vein spreading, typed dungeon spawner and chest initialization, and scalar geode generation with cracks and buds. Six sealed cases match both originals; full Overworld biome decoration is not part of this verified scope.

The tree slice handles straight, fancy, and forked trunks, plain/bush/fancy/pine/spruce/acacia canopy placers, leaf-distance updates, bee nests, and fallen-tree decorators. Shared region mutations and final chunk and POI ordering are supported for one-biome sources; structured and mixed-biome shared operations remain unimplemented.
