# Detached placed-feature slice

This module holds a bounded nine-chunk generation region, the explicit placement-modifier chain, and the implemented block-state providers and configured features. It uses the verified surface and carver exports to build the base terrain. The stock unstructured path sorts the source biomes’ registered features, derives per-step global seed positions, and restricts execution to the sampled chunk neighborhood. Only implemented configured feature types are supported. The probe is off by default and the opt-in slice below remains partial. It does not perform structured or mixed-biome shared decoration or write a live world. The separate [flat Void protochunk writer](JAVA-VOID-CHUNK-GENERATION.md) uses the same placement engine to write Anvil chunks at the features stage.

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

## Detached framed probe

`--features-stock-slice PATH` enables a partial `features` v10 adapter and
points to the verified feature facts export. The same run needs the verified
surface and carver exports. It accepts explicit named placement of forest
rock, giant brown and red mushrooms, mushroom island vegetation, both named
bamboo placements, lava lakes, underwater magma, amethyst geodes, and the
clay, grass, gravel, and sand disks. The
slice requires Overworld bounds, a fixed biome source and the supported
placement chains documented by the corpus: a bounded count followed by
in-square and MOTION_BLOCKING for rock and mushrooms, WORLD_SURFACE_WG for
some-podzol bamboo and lava lakes, OCEAN_FLOOR_WG for the four disks, or
the uniform full-height range for underwater magma and geodes. No-podzol bamboo takes no modifiers. Inputs
outside this scope return `unimplemented`; the adapter executes actual
feature code and does not select by the rig case name or return a stored
result.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --surface-assets "$SURFACE_EXPORT" --carver-assets "$CARVER_EXPORT" \
  --features-stock-slice "$FEATURE_FACTS_EXPORT" \
  --probe features --gate observe --report features-slice.json
```

The pinned upstream used for native comparisons needs its original local
bundle at `oracle/jars/server-26.4.1.jar`, as documented in
[the inventory instructions](JAVA-ORACLE.md#full-parity-inventory).
`--gate observe` measures the complete 640-case feature probe without
claiming that the slice or full gate passes. Neither these assets nor this
flag enable live world generation on the server.

The regular stock terrain handoff preserves pure pending block-entity marker maps, rather than rejecting the native `DUMMY` rows that features such as deep-dark sculk patches leave. Pending insert/remove history is distinct from materialized block entities; the saved order follows the native ProtoChunk-to-LevelChunk map/set sequence. The `SculkPendingHandoffTest` uses the stock flat generation factory with a small deterministic Deep Dark dimension and actual stock registered features, checks every marker against its block state and writes/reopens a FULL Anvil center. Mixed pending/real marker order and live sculk block-entity ticking remain outside this claim.
