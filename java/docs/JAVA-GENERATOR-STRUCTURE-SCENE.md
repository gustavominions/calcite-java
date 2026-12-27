# generator structure scenes (CAL-2498 / #1767)

Native source: `f1d87082ffd0b58d79f211140ca115226d289bf3`,
`render/generate.calx` (`drawn`), `render/generator.calx` (`Grown.open`),
`render/command.calx` (`placed`) and `render/scene.calx` (`structure_in`, `read`).
The Java standalone stock generator uses its ordinary fresh cohort and writes
only disposable private Anvil slots. There is no live server, plugin,
user save mutation, synthetic structure geometry or GPU path in this addition.

The generator now accepts `--structures` and `--structure ID` with
`--look`. The two options are independent.

* `--structures` generates the requested drawing centers, collects only
  actual named start references from their generated saved NBT, and makes
  missing outside owners at most once. It uses the same saved renderer's
  actual starts, whole/piece bounds, rays and hidden-line alpha. The owners'
  own references are not visited recursively; outside terrain is not drawn.
* `--structure ID` generates the search area's centers, selects the nearest
  actual start in those centers, then makes missing centers across the whole
  selected structure's saved box. It uses the saved box's vertical range
  unless `--y` was specified. The search area is bounded to 262144 centers,
  the resulting drawable scene to 4096; this mirrors native separate checks.
  Absent names produce the discovered IDs without changing the destination.
* Both options use the existing ordinary fresh-stock execution path, rather
  than introducing a second generator, a shared mutable neighbor world or
  a new rendering algorithm. Output publication remains the existing atomic
  PNG replacement. The private region is removed on return or failure.

Examples (the local exported stock bundle is required, as for other
generator pictures):

    --render-generator vanilla --assets DIR --seed 42 --look 45,32 \
        --area -736,464,-721,479 --y 44,58 --structures --size 80,72
    --render-generator vanilla --assets DIR --seed 42 --look 45,32 \
        --area -736,448,-721,463 --structure shipwreck --size 80,72

`StockGeneratorStructureSceneTest` checks invalid flag combinations,
independent search/scene boundaries and, with the existing five stock asset
environment variables, actual seed-42 shipwreck generation. The positive
owner is (-46,28), its final saved piece and whole box
(-736,47,451)–(-728,55,478); (-46,29) holds its actual named reference.
The expected saved scenes use independently generated ordinary stock
centers physically written to and reopened from their own Anvil directory.
The adjacent overlay draws a single requested chunk, while selection of the
owner places terrain across both chunks, without inventing the structure.

Optional `CALCITE_TEST_NATIVE_STRUCTURE_SCENE_WITNESS` points to a separately
recorded native `Generator.full` receipt directory containing the
`-46_28.dense`, `-46_28.nbtlist`, `-46_29.dense` and
`-46_29.nbtlist` files. The test checks sealed SHA-256 receipts and reconstructs
the independent native dense block/biome and raw structure NBT in a private
Anvil reader. The witness was recorded from Calcite
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, Calx compiler
`ff3db0faa`, normal Overworld, seed 42, structures enabled, two-by-two row
order; only the two specified centers are used. This is a comparison of
rendered pixels using the same Java scene implementation and independent
native generator output, not a comparison to native rendered PNGs or proof
of all structure generation, historical saves, arbitrary generators, native
region scheduling, or plugin-enabled pictures.

## verification and subsequent palette boundary correction

The positive Java route checks passed: 5760/5760 adjacent overlay pixels
and 5760/5760 selected picture pixels match independently generated Java
saves (11,520/11,520). Both actual native start bounds (including the final
placement-adjusted y coordinates) and the adjacent named owner reference
also match.

The initial native raw-derived image discrepancy was separately traced to
the mixed binary NBT palette renderer, not terrain generation.
`JAVA-RENDER-MIXED-PALETTE.md` records the direct native-vs-Java raw receipts
and exact pre/post result with the same physical palette writer:
393,216 block states, 393,216 upscaled biomes, 4,096 height cells and
all ordered post/ticks match across four requested centers; corrected
palette decoding matches both independent raw-derived scenes across
11,520 pixels. One block-entity list order mismatch in the shipwreck
owner remains separate from the renderer (identical entity data by
position). The optional strict native scene comparator remains an exact
pixel gate, not an approximate or normalized visual comparison.

The later private picture generation owner also uses the proven adjacent
terrain receipt for generated structure scenes. In the actual seed 42
normal-stock Nether fossil case, drawing the two northern chunks requests
the one outside fossil owner only; selecting the fossil from the south
requests the one missing northern box column. The subsequent scene
renderer receives the same finished physical files and structure
geometry as the independent owner. No recursive reference generation,
broader structure support or live world mutation is implied.
