# Detached placed-feature slice

This module holds a bounded nine-chunk generation region, the explicit placement-modifier chain, and the implemented block-state providers and configured features. It uses the verified surface and carver exports to build the base terrain. It does not register the complete features oracle, perform biome decoration or write a live world.

Use the exact pinned Calcite checkout and a local verified 26.4.1 server bundle to derive the local fact and feature graph file. None of these generated files belongs in version control.

```sh
python3 java/tools/extract-feature-facts.py /path/to/pinned/calcite /path/to/server-26.4.1.jar /tmp/calcite-feature-facts.gz
CALCITE_TEST_FEATURE_FACTS=/tmp/calcite-feature-facts.gz \
CALCITE_TEST_SURFACE_ASSETS=/tmp/calcite-surface-materials.json.gz \
CALCITE_TEST_CARVER_ASSETS=/tmp/calcite-carvers.json.gz java/build.sh test
```

The asset loader verifies the compressed SHA-256 before inflating, checks the payload digest, and imposes a 1 MiB limit on both representations. The portable regression uses an authored weighted, filtered placement through the upstream-shaped region and compares exact ordered bytes by digest. It never reads a saved world or launches the listener.
