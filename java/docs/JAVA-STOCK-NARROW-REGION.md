# Native narrow ordinary detached region storage

The pinned native `worldgen.terrain.Filled.states` holds unsigned 16-bit
stock state IDs, while its separate `wide_states` handles larger IDs.
`worldgen.region.RegionChunk.of` scans actual states and counts, keeping
only through the last section containing **anything but canonical air**.
`Region.reach` grows a trimmed column by complete sections as writes reach
it, filling new rows with canonical air. `section_state` can read the raw
cave/void-air state even when `state_at` returns air for a section whose
non-air count is zero. A normal set of canonical air in an all-air section
is a no-op; a bulk section set still reaches the section. The original
Java feature cohort stored every full-height dependency in an `int[]`.

`NarrowRegionBlocks` ports this detached mutable owner as unsigned `char`
rows with the exact section-rounded logical length, separate from its backing
capacity. The stock heightmap, ordinary setter, bulk ore writer, predicate
and layer scans use the already owned rows. Raw reads beyond the stored
extent yield canonical air, but reads within occupied sections still check
the actual held length. Existing non-air counts, final-height update order,
raw-vs-normal reads, flags, marks, POI/block-entity/queue checks and original
registered state facts are unchanged. There is no section re-trimming after
writes, no all-air-state substitution, and no lossy signed-short conversion.

Only a genuinely fresh ordinary stock noise cohort may choose the narrow
storage: authenticated named stock climate/End source, pinned noise
settings and standard stock world bounds, exact stock state registry, no
saved, shared, supplied-base or retrogen input, no explicit density/biome
comparison owner. Other constructors and explicit, retained, wide and
custom state/biome owners retain the complete `int[]` representation and
their existing gates. No generation, structure, storage, player, entity,
registry, plugin or write admission is enlarged.

The final detached handoff uses the existing `StockGeneratedSections`
packer, with the native missing/uniform section case and one recycled
4,096-cell conversion row for held mixed sections. This avoids recreating
a complete dense world-height `int[]` at handoff. Final stock heightmaps
walk the same held rows and counts. The generated palette's storage/wire
format, its registry conversions and its independent Sub4 comparison owner
are unchanged. The narrow mutable storage does not escape the synchronous
handoff into the resulting `WorldChunk`.

## Independent native source and cold evidence

`stock_narrow_region_fixture.calx` uses the pinned native compiler
`d41d6e119a66983359184bdde464281da7c4debb`, actual stock 26.4.1 registries
and native `RegionChunk.of`, `set_block`, `set_section`, `state_at`,
`get_height`, `Region.reach`, mark and scheduled queue owners. Nine columns
include completely empty, full, partially occupied, all-air cave/void-air,
noncanonical highest section, and high unsigned stock state 37,670 (pale
moss block). Twenty-five ordinary/bulk/no-op writes, marks and deduplicated
queue operations at signed seams make 26 exact cuts. Java compares native
logical extents, non-air counts, raw and normal block reads (7,667,712 each),
all heightmaps and ordered mark/queue receipts against both narrow and its
independent original dense image. Wide and rebound registry identity
controls retain the dense owner.

Native `decorated_parts` creates the real `INITIALIZE_LIGHT` parked body
for four of these columns. Java uses the existing corresponding
`parkOrdinaryInitializeLight` owner, not a fabricated FULL status. Native,
Java dense and Java narrow give **all 23,777 raw bytes exactly**: signed
position columns 0 / 1 / 4 / 8 at 6,930 / 4,874 / 7,109 / 4,864 bytes.
Each native and Java body is independently written and reopened physically
cold. There are 131,072 exact block and 131,072 exact biome IDs, six
heightmaps, postprocessing, both queues, structures and the real stage
metadata. The original unlit native transcript is 10,910 bytes SHA-256
`9c137cd88876a043d25e8935c01e82444d80ca358916c1a82e5644b5a7534301`.

`StockDecorationScheduleTest full` additionally executes the actual current
ordinary fresh production owner against the three previously sealed native
`Generator.full` positive sources: Overworld seed42(-46,28), Nether
seed42(0,0), End seed42(70,17). All 229,376 block IDs and 229,376 biome IDs,
608 kelp/seagrass/crimson/fire/chorus cells, heightmaps, marks, both
scheduled queues, structures, block-entity rows and stored fields match.
Each native and Java FULL body passes its own cold storage proof. Native
unlit and Java lit raw bytes differ by stage and are not asserted equal.
The existing wide feature, retained height/tick/mark, stock heightmap,
stock ore, generated section/wire/physical, layered feature and declared
feature regressions also pass.

Run `StockNarrowRegionTest` with `CALCITE_TEST_PLAY_ASSETS` for the bundled
native witness and actual Java physical cuts. For independent native
reproduction, copy the Calx reference module under `src/test`, compile
with the pinned compiler and use `reproduce-stock-narrow-region.py
--classpath <classes-and-resources> --native <fixture> --assets
<verified-stock-assets-folder>`.

## Scoped A/B

`StockNarrowRegionPairRunner` loads original and candidate stock worldgen
classes in separate classloaders in each fresh JDK21 process. Each measured
sample creates 27 detached region bodies from actual prebuilt stock
terrain/quart sources, runs ordinary stock features and three compact
center handoffs (Overworld, Nether and End). Terrain/biome generation and
input construction, complete state/height/queue/palette checksum, and disk
I/O are outside the timed interval. Five warmups and five alternating pairs
per fork, CPU7, three independent forks, `-Xms900m -Xmx1400m`.
Only the held mutable **block backing arrays** are counted as retained
bytes (not total heap or all generation memory). Thread allocation measures
the actual detached preparation, feature pass and center handoff.

The final 15 original/narrow pairs all return the same state, height,
mark, queue and palette hash `4d039b8a6e626384`. Pooled medians:

| scoped sample measure | original | narrow |
| --- | ---: | ---: |
| held block backing, before features | 8,257,536 B | 1,482,752 B |
| held block backing, after features | 8,257,536 B | 1,548,288 B |
| allocated bytes | 9,618,640 B | 3,014,072 B |
| wall | 45.246 ms | 45.648 ms |
| thread CPU | 18.333 ms | 20.104 ms |

All 15 favor narrow for held backing and allocation: 82.04% less backing
before features, 81.25% after, and 68.66% fewer allocated bytes across the
whole measured detached preparation/feature/handoff cut. Wall is mixed
(7/15 wins), CPU is mixed (8/15, median pair 1.030x favorable), and pooled
CPU median is 9.66% higher. The final per-fork CPU medians are
17.399→18.743, 43.093→41.473, 17.056→17.682 ms; no repeatably established
elapsed or CPU improvement. The initial prototype had identical backing
and allocation gains but more dispersed fork timings; the final bounded
refinement uses the checked held extent for occupied sections and the
native uniform-section case before any mixed scratch conversion. This is a
source-memory tradeoff, not a whole-terrain or server-tick speed claim.

The final structure-enabled seed42 shipwreck FULL regression at (-46,28)
also exactly matches its prior actual native 98,304 blocks, 98,304 biomes,
starts/references and own cold physical saves. The native unlit and Java
lit bodies differ in light stages. No additional structure or live
admission follows from the storage change.
