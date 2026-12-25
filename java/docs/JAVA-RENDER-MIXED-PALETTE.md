# mixed binary NBT render palettes

The ordinary 26.4.1 section writer uses a compact block name string for a
block's default state and a compound containing the ID and properties for
a nondefault state. Physical binary NBT lists have a single element type.
When those names and compounds occur together, the writer represents
each simple name by a one-entry anonymous compound, whose key is the
empty string. This is the mixed-list representation already understood by
the ordinary chunk reader (`ChunkSectionNbt` and `ChunkSidecarNbt.item`).

The map, slice and scene loader previously sent those anonymous compounds
straight to its block palette decoder. The compound had no `id` field,
so it became clear and real blocks disappeared from the image. The fix
applies the existing exact one-level item unwrapping at the shared palette
list boundary. A compound with additional fields is not an anonymous
wrapper and is not silently taken as a simple name. No state IDs, shapes,
colors, terrain, light data or world generation math are changed.

The regression creates actual ordinary mixed-state NBT via
`ChunkSectionNbt.withPalette`, writes and reopens Anvil, proves two simple
names and one property compound physically form the mixed binary palette,
and checks 4,096/4,096 state IDs against the ordinary reader. It compares
all 3 map and scene views, both supported slice views, and all three
filtered picture paths against the equivalent all-compound representation.
The old loader fails the first block map; the fixed loader matches all 11
picture variants. An ambiguous compound carrying both the empty key and
an unrelated key is not unwrapped.

## Independent native validation

The generated shipwreck test originally discovered a discrepancy between
a scene of ordinary Java generated saves (physical mixed binary palettes)
and a native Calx witness reconstructed as an all-compound palette. The
root cause is the render palette boundary, not generated terrain.

Direct matched native `Generator.full` versus Java
`StockWorldGeneration.begin/take` on these four stock normal Overworld
centers, seed 42, structures enabled, in the same z-outer/x-inner order,
demonstrated all four dense receipts byte-identical on Java
`05356a51` against native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`
with compiler `ff3db0faa`:

| Center | raw states (98,304) | upscaled biomes (98,304) | final heights (1,024) | ordered post and ticks | structures | canonical metadata |
| --- | --- | --- | --- | --- | --- | --- |
| (-46,28) | exact | exact | exact | exact | exact | block entity order differs |
| (-45,28) | exact | exact | exact | exact | exact | exact |
| (-46,29) | exact | exact | exact | exact | exact | exact |
| (-45,29) | exact | exact | exact | exact | exact | exact |

Totals: 393,216/393,216 block IDs, 393,216/393,216 biome IDs and
4,096/4,096 height cells; structures, ordered post-processing and ticks,
generated entity lists and block-entity data by position all match. The
two shipwreck block entities in (-46,28) have the same fields and seeds but
opposite list order: native real map/set order versus Java's y/z/x sort.
The strict canonical metadata comparison is 3/4, not 4/4. This independent
list-order gap belongs to the feature entity-save owner, not the picture
loader. No whole-world generation, light, live server or performance
equivalence is inferred from this four-center unlit witness.

Independent receipt reconstruction reproduces the old picture discrepancy
exactly: using the actual stock `ChunkSectionNbt.withPalette` writer for
the Java raw receipts and the all-compound representation for native raw
receipts, the old loader has 3,538/5,760 different outside-overlay pixels
and 2,780/5,760 different selected-structure pixels. The fixed loader has
0/5,760 and 0/5,760 differences (11,520 exact pixels) without changing
either raw receipt. Seven prior saved-map/slice/scene/filter/structure and
generator-planning suites also pass (asset-heavy generator cases in those
specific regression invocations were not run).

The actual fresh stock route was rerun after the correction with the
sealed native receipt: generated outside-owner overlay and selected-bounds
CLI match independent ordinary generated Java saves in all 11,520 pixels,
and independently reconstructed native raw terrain and actual structure
metadata in all 11,520 pixels (0/5,760 differences in each image).

The list-order difference recorded above was independently fixed in the
subsequent [generated block entity owner change](JAVA-GENERATED-BLOCK-ENTITY-ORDER.md).
Repeating the same four-center native witness produced 4/4 exact canonical
metadata receipts, including ordered block entities. The historical
pre-fix measurement remains shown for provenance.
