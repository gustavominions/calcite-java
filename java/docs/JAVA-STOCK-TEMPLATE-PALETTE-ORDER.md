# stock structure template placement order

Calx `worldgen/template.calx:load_palette` partitions the loaded palette into
static full blocks, other blocks, then blocks carrying NBT, sorted in y/x/z
order within each group. A traversal in y/x/z alone can yield the right final
blocks but enqueue the wrong fluid ticks. This happened in a wet stock
`woodland_mansion/1x2_a9` storage room without any plugins or custom packs.

Mansion, end city, nether fossil and igloo placement now consume the same
ranked view as the other stock template placers. One immutable view per loaded
palette is retained by its decoded template; already ranked data are reused.
No generated terrain or world/seed state is cached. Detached workers keep
their own decoded ownership. No new template or runtime admission was added.

`StockMansionPaletteTest` uses the verified stock 26.4.1 bundle and feature
facts. Its native oracle, `java/tools/native_stock_mansion_palette.calx`, calls
the actual Calx template-piece placer at `0a957126`. Two official storage
rooms, two terrains (wet and dry, including negative chunk coordinates), four
rotations and three mirrors yield 48 placements. The test checks 1,179,648
state words, ordered block/fluid ticks (16,092 fluid ticks), post-processing
lists, 1,632 block entity rows, entity rows, and caller and region RNG tails.
Compound NBT keys are canonicalized; list order and field values are not.
The canonical 5,221,728-byte transcript has SHA-256
`d980dd35680ec21184c22a12077d67d2dc808577d2f25fb1e64b306cdc617796`.
Pass the native stdout file as the test's only argument for field-by-field
comparison, or omit it to verify the pinned transcript hash.

All 48 center columns also pass lit FULL materialization and real Anvil
save/read-only reopen, preserving the Java terrain body bytes, block states,
ordered scheduled ticks and block entity list. This is a stock placement
and storage check, not an end-to-end server latency or full-parity claim.
