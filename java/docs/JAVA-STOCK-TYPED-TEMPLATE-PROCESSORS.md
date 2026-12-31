# stock authored template processor programs

Native `template.calx` reads its authored processor list into
`Processor`, `ProcessorRule`, typed block sets/tests, position tests,
result state IDs and NBT modifiers. `process_infos` then runs them in
order, `cap` finalizes after the ordinary processors, and each capped
list uses the position-seeded native Fisher-Yates order until its
number of changed blocks is reached. No rejected input reads the
location; no missed block predicate consumes a chance draw.

The Java stock catalog now owns `StockProcessorProgram`: the complete
named 26.4.1 authored list grammar in the verified archive (40 lists).
It resolves immutable holder matchers, state IDs, probability and axis
constants, output states and append-loot table data before visiting
palette rows. The actual template caller preserves the original per-row
RNG, placement RNG vs positional draws, short circuit, reference
coordinates, metadata merge, capped full-list scan, result comparison
and native shuffle. The four authored caps have constant limits; the
shuffle uses a private primitive index array, never retained positions
or a generated result. The old raw `StockStructureProcessors`
interpreter is unchanged. The catalog shares only its finite immutable
source programs between detached workers, with no global position or
world-result cache.

The ordinary default selects only the four physically proved and timed
named lists: `fossil_rot`, `fossil_coal`, `fossil_diamonds`, and
`trail_ruins_houses_archaeology`, and only where the existing fresh
stock detached region owner is admitted. Named raw, explicit inline,
retained/imposter, live/shared and nonstock bodies remain on their
existing interpreter. Other named lists are available only in the
explicit source-reference lane, not promoted by these measurements.
Both existing `TemplateDecoration` and `StructureTemplatePlacement`
use the same verified named catalog and existing caller gates. No
new structure/feature placement, NBT type, provider or custom admission
is added.

## actual native and physical source proof

`java/tools/native_stock_typed_processors.calx` reads the actual named
authored fossil coal and diamond configurations through original native
`read_fossil` and executes original `place_fossil`. It also selects the
actual authored rigid `trail_ruins/buildings/group_hall_1` single-pool
element in the actual stock `trail_ruins/buildings` pool, reads its
native authored processor list, and runs original `place_in_world`
with the exact ordinary pool-element settings adapter: structure block
ignore, jigsaw replacement, the actual named list, rigid projection,
known shape, ordinary center bounds, waterlogging and finalization.
This last source adapter does not claim a full native pool-manager or
structure traversal. Java exercises its actual existing authored
`StructureTemplatePlacement` owner for that element, not a new
placement route.

The native raw receipt is 3,566,562 bytes, SHA-256
`908dbb07357f55643c0f22b90068a7c68f59bf5ab3c31fa659b5c7cb5fda18f2`.
`NativeStockTypedProcessorsTest` verifies all 40 names compile, and
compares actual raw/typed and native in six positive stock placements
(two seeds each): 884,736 complete local-region blocks, 6,144 final
heightmap entries, native next RNG and 18 ordered archaeology FULL
brushable block-entity rows including exact loot table and seeds. All
six actual Java FULLs are physically written and reopened; raw and
new path produce identical full bytes, with the native central body
and exact native full archaeology entries. The explicitly typed
existing native village processor order regression also matches its
original 8 placements (552 non-air cells), 8,964-byte receipt SHA-256
`bc021fdd1fdaeb85ff41d86295f64a95d3e76647a6f67744eb36bdc65482fe61`.
The source-reference list `mossify_70_percent` remains the existing
raw default. Inline/interpreter, imposter and exact named default
selection controls, plus 128 raw/typed comparisons of the stock
`high_rampart` axis/random rule, preserve the prior behavior.

A separate synthetic direct-template probe of the same archaeology
building (not its authored pool-element path) exposed an unrelated
existing Java raw discrepancy: all brushable rows and loot matched,
but its kept jigsaw block entities omitted two native zero-valued
`selection_priority` and `placement_priority` fields. That is not
claimed fixed here. The actual stock pool-element path replaces the
jigsaws before execution and the complete native metadata agrees.

Reproduce the native fixture with pinned d41d6e11 and the native
source tree containing `oracle/jars/server-26.4.1.jar`. Run the Java
test with `CALCITE_TEST_PLAY_ASSETS` set to the verified stock data.

## actual scoped performance

`BenchmarkStockTypedProcessors` compares the two named raw/typed
owners over the same six actual authored placements, in fresh local
regions with the same seeds and state/BE/RNG receipt. Timing excludes
region setup and subsequent digest computation, includes the actual
placement as a whole, not just a rule loop. Three fresh JDK21 JVMs
pinned to CPU4, six warm rounds then ABBAABBA. All 24 timed complete
region/BE/RNG receipts SHA-256
`08f3bd8d936ac1974697de156219606d9c2339eb9a1d5d5c6ea1c51128e517d7`
agree and all 12 adjacent raw/typed pairs improve wall, CPU and
allocation. Raw per-fork observations are in
`java/docs/evidence/native-stock-typed-processors-abba.tsv`.

| fork | raw wall median ms | typed wall median ms | raw CPU median ms | typed CPU median ms |
| --- | ---: | ---: | ---: | ---: |
| 1 | 45.35 | 19.21 | 19.75 | 8.69 |
| 2 | 40.93 | 22.71 | 16.50 | 8.04 |
| 3 | 51.58 | 11.74 | 19.89 | 8.48 |

Median of fork medians: 45.352 to 19.208 ms wall (2.361x), 19.752
to 8.485 ms CPU (2.328x), and 25,315,024 to 4,239,744 allocated bytes
(-83.25%). These are warm Java-vs-Java scoped placement results, not
whole-server performance, Calx throughput or startup improvement.
