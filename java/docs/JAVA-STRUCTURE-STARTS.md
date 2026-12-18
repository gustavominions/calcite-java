# Detached Java structure generation

This Java module ports the pinned structure-set placement, active biome filtering, stronghold rings, saved NBT for implemented structure types, and the terrain adjustment kernel. It is not advertised as the complete structures oracle and is not used by the server scheduler. A request that needs an unsupported start must fail instead of silently dropping it.

The local bundle-derived export is optional and not checked into the repository. It contains structure settings and tag selectors, plus the three dimensions of each template, not its blocks, entities, connectors or binary data.

```sh
python3 java/tools/extract-structure-assets.py /path/to/server-26.4.1.jar /tmp/calcite-structure-assets.json.gz
CALCITE_TEST_STRUCTURE_ASSETS=/tmp/calcite-structure-assets.json.gz \
CALCITE_TEST_SURFACE_ASSETS=/tmp/calcite-surface-materials.json.gz java/build.sh test
```

The loader checks the archive SHA-256 before reading compressed data, bounds both encoded and decoded sizes to 1 MiB, and checks the payload SHA-256 before decoding. The detached test uses only an authored seed, coordinates and ordered-output digest. The same nonzero fossil terrain contribution was replayed independently with the real 26.4.1 strict-math adapter and the pinned original Calcite implementation. The scalar terrain kernel test checks 54,120 exact raw float outputs across all terrain adjustment modes and junctions. Neither the engine nor the suite currently claims complete structure, decoration or server parity.
