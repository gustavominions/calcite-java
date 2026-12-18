# Detached chunk NBT oracle

`chunk_nbt` ports the bounded, detached chunk read/write contract from Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It uses Java's existing registry and
palette data, canonicalizes disk palettes and section light, keeps chunk-local
scheduled ticks, and handles terrain metadata, heightmaps, blending, protochunk
entities, and retrogen. It reproduces the original ordering of recoverable
diagnostics and deferred palette failures. It is **not** the live world's region
writer or a historical migration pipeline. Neither the live NBT byte/depth caps
nor save-owner constraints are changed.

## Keep the three fixture groups separate

| Group | Java equals original Calcite | Java equals official 26.4.1 parser | What was actually exercised |
| --- | ---: | ---: | --- |
| Published, unmodified | 265 / 265 | 265 / 265 | **265 negative/no-chunk responses.** The fixtures use legacy uppercase `Status` or lack status; both implementations require lowercase `status`. |
| Same fixtures with only the status key corrected | 265 / 265 | 265 / 265 | **217 NBT writes, 46 serialized failures, 2 no-chunk responses.** These are supplemental executions, not extra sealed original cases. |
| New 5141 fixtures | 9 / 9 | 3 / 9 | Valid current per-block biomes and quart noise biomes, generalized retrogen, and specifically selected native/Vanilla differences. |

The new 5141 fixtures intentionally capture six **verified upstream differences**.
Calcite saves its own `calcite:provider_biomes`, which the stock parser drops.
Calcite adjusts beacon levels/effects, vault ejections, crafter disabled slots
and saved gateway exits, whereas the detached Vanilla probe preserves the
original block-entity tags in those cases. Both report the same invalid retrogen
list warning, but Calcite drops the retrogen record while Vanilla emits a
partially decoded record. This port follows original Calcite on those six cases.
These supported snapshots do not certify all historical chunk schemas, custom
registries, live block-entity loading, or world generation.

Run `./build.sh test` for selected corrected and current cases. To reproduce
the three comparisons against real references:

```sh
./build.sh build
python3 tools/verify_chunk_nbt_probe.py \
  --upstream /checkout/of/pinned/calcite \
  --classes target/jdk-build/classes \
  --native-adapter /path/to/original-calcite-rig \
  --vanilla-adapter /path/to/official-26.4.1-framed-rig \
  --report terrain-chunk-oracle.json
```

Use the checkout's original Calx rig and an offline build of its
`oracle/vanilla-adapter` using the checksum-verified 26.4.1 server bundle.
These invoke the serialization probes, not a Minecraft server or a real world.
