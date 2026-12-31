# Native ordinary detached decoration schedule

`worldgen.features.Decoration` and `Decorating.new/features` inventory the
actual nine noise-biome columns, intersect their IDs with the source's
possible biomes, unite the precompiled step rows, and dispatch the set bits
in ascending global feature order. The native feature seed is the decoration
seed plus the original feature index and step*10000. Java previously built a
boxed set of all quart IDs, a second set of biome names, a list of biome
masks, and a fresh `Entry` for every selected feature at each center.

The ordinary fresh stock `StockDecorator` now lazily borrows one immutable
registry-ID-indexed set of step word rows. Each step retains its existing
sorted holder ordinals. Uniform noise-biome sections are read once; other
sections contribute only their actual 64 cell values, not their historical
palette keys. Each selected rank is visited in ascending order, using the
existing per-decorator named holder cache, exact existing feature seed call,
and original registered biome-context placement. The structure callback still
runs before every one of the eleven feature steps, including empty steps.
There is no native `c_biome_skip` or flat-predicate promotion here: every
existing placement and biome check still runs.

The production caller is the normal fresh detached stock noise cohort with
no saved, shared, retrogen/strict-neighbor or positive-gap source. The
registry, facts and held nine stock chunk identities must agree, and the
source must be an authenticated named climate preset or stock End source.
Fixed, checkerboard, written/foreign, inline, oversized-step, wrong palette
shape/registry, retained, shared, and live sources preserve the existing
scalar path and its original checks. There is no new generation, structure,
registry, biome, saved-data, plugin or placement authority.

## Independent native witness

`stock_decoration_schedule_fixture.calx` uses the pinned native compiler
`d41d6e119a66983359184bdde464281da7c4debb` and the verified 26.4.1 jar.
It reads the actual named Overworld, Nether and End source catalogs. It
compares the native `Decoration.steps` global ranks, independently unions the
authored biome-step holders read by native `Catalog.read_placed_set`, and
runs the actual native `Decorating.new` and `seed_feature` for each selected
rank. Java checks all 239 global ranks, 115 complete nine-column inventories,
and 6,581 ordered feature seed sentinels against both the packed route and
its original name/BitSet route. This includes every source singleton, mixed
columns, eligible but unused old palette slots, source-foreign cells, and
registry/shape fallback controls. The bundled native transcript is 402,706
bytes, SHA-256
`8661f33b52c35290b1227cfbaae138f33f5e05def0e833d3b2752f758d86e2bc`.

The native actual `Generator.full` then dispatches ordinary stock generation,
not an isolated feature fixture. Seed 42 has the following positive cuts:

| source, chunk | native dense blocks / biomes each | positive feature cells | native / Java raw bytes |
| --- | ---: | ---: | ---: |
| overworld (-46,28), no structures | 98,304 | 429 kelp/seagrass | 23,100 / 28,391 |
| nether (0,0) | 65,536 | 38 crimson/fire | 21,518 / 36,898 |
| end (70,17) | 65,536 | 141 chorus | 23,209 / 30,307 |

All 229,376 block IDs and 229,376 block biome IDs match, including the two
biomes in the End column. Final heightmaps, postprocessing marks, both
scheduled queues, structures, block-entity rows, DataVersion, Y position,
LastUpdate and InhabitedTime match. Each native and Java body is
physically written and reopened cold. Native unlit and Java lit FULL raw
bytes are deliberately *not* asserted equal. An additional current
structure-enabled stock generation regression at seed42(-46,28) matches the
prior actual native shipwreck FULL witness: all 98,304 blocks, all 98,304
biomes, complete native starts/references, and physical cold saves. No
synthetic accepted structure or new structure placement authority is claimed.

The sealed native receipts have SHA-256:

- overworld `b4f52a36adc6d03271cc617110ef71a8821e96af0b85ad2f0e228cbfca41c28c`
- nether `30473f3ce5d0d5ef567746045db4b10ac18dea06aa9f8f43f244c7e830b797e2`
- end `f06b20c5fb1d30423971e5ce3ffd5b56e18fff9f62f215e8ef767445597d8b9f`

Run `StockDecorationScheduleTest` with `CALCITE_TEST_PLAY_ASSETS`; pass
`full` to regenerate all physical production cuts. To reproduce independently,
copy the Calx reference module under `src/test`, compile with the pinned
compiler, then use `reproduce-stock-decoration-schedule.py --classpath
<classes-and-resources> --native <compiled-fixture> --assets <stock-assets>`.
The reference executable accepts an optional named dimension for independent
under-test runs; the ordinary reproduction checks all three.

## Scoped A/B

`StockDecorationScheduleTest bench` prepares 18 actual stock resolver
nine-column quart inventories across the three dimensions and signed seams.
A measured sample contains 432 selections plus the complete ordered rank/key
traversal, with no terrain generation, holder compilation, feature execution,
or storage in its timed interval. Six warmups and five alternating scalar /
packed pairs in each of three fresh JDK21 processes pinned to CPU7, 650 MiB
fixed heap. The baseline is the original boxed-cell inventory and actual
`FeatureSchedule.forBiomes`; the candidate uses the immutable word rows.
All 15 pairs have identical rank/holder hash `6d8df75b646a7220`, and all 15
favor packed for wall, CPU and allocation:

| scoped measure, pooled median | original | packed |
| --- | ---: | ---: |
| wall | 58.945 ms | 5.077 ms |
| thread CPU | 56.058 ms | 4.625 ms |
| thread allocation | 850,696 B | 41,520 B |

11.61x wall, 12.12x CPU, 95.12% fewer allocated bytes for **selection and
ordered rank traversal only**. Each fork median favors packed. This is a
Java-vs-Java component measurement, not full generation throughput, native
runtime comparison, whole-server tick speed, or a revision closure.
