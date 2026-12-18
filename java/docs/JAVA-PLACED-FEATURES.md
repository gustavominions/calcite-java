# Detached placed-feature slice

This module holds a bounded nine-chunk generation region, the explicit placement-modifier chain, and the implemented block-state providers and configured features. It uses the verified surface and carver exports to build the base terrain. The stock unstructured path sorts the source biomes’ registered features, derives per-step global seed positions, and restricts execution to the sampled chunk neighborhood. Only implemented configured feature types are supported. It does not register a complete features oracle, perform structured/shared decoration, or write a live world.

Use the exact pinned Calcite checkout and a local verified 26.4.1 server bundle to derive the local fact and feature graph file. None of these generated files belongs in version control.

```sh
python3 java/tools/extract-feature-facts.py /path/to/pinned/calcite /path/to/server-26.4.1.jar /tmp/calcite-feature-facts.gz
CALCITE_TEST_FEATURE_FACTS=/tmp/calcite-feature-facts.gz \
CALCITE_TEST_SURFACE_ASSETS=/tmp/calcite-surface-materials.json.gz \
CALCITE_TEST_CARVER_ASSETS=/tmp/calcite-carvers.json.gz java/build.sh test
```

The asset loader verifies the compressed SHA-256 before inflating, checks the payload digest, and imposes a 1 MiB limit on both representations. The compressed v5 digest is `80612244ad1dd530254ea09c0f8ef9de2ec49d791d56325863de83d25cb0f765`. Portable tests check ordering and cycles. The opt-in region regressions replay authored weighted and filtered placement, cold-surface placement (ice, snow, and snowy grass), and a stock Void platform (255 stone blocks and one cobblestone) against digests independently matched with pinned Calcite and official 26.4.1. They never read a saved world or launch the listener.

The End slice also handles chorus growth, gateway markers and exit data, active/inactive podiums, and registered or explicitly configured obsidian spikes with crystals. UUID noise is retained internally and masked only in the comparator serialization, as in the original probes. All seven sealed stock End cases were replayed against Calcite and freshly run official 26.4.1.
