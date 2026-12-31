# Current stock non-pure discarded ore intervals

The current pinned stock coal buried, four diamond variants, gold buried
and lapis buried configured ores each have four ordered targets: two
ordinary block tags, a combined height/tag rule, and a final tag fallback.
In particular tuff uses the height-specific target at Y 4 through 2031.
Native `build_ore_info` therefore marks **all seven non-pure**. Its
all-pure C `ore_vein_place` path is not a stock caller for these ores
and is not enabled by this change.

The actual native `worldgen/features.calx::ore_vein` generic owner
first consumes every original sphere radius draw, applies its eligible
no-air occupied-section band, traverses merged X/Z/Y intervals with
a held raw column, tests the original ordered rules, checks air exposure
in DOWN, UP, NORTH, SOUTH, WEST, EAST order and writes through the
section owner. Java's previous generic branch used repeated per-cell
region lookups and did not apply the no-air section band to the
combined-rule authored ores.

Only the exact named configured definitions in the pinned SHA-verified
FeatureFacts source take the new route. Their existing four-rule
program is checked, compiled into two immutable first-match block
tables (inside and outside the authored height interval), and checked
against all three air IDs to prove the no-air band applies even though
the native pure classification is false. All original sphere geometry
and radius RNG remain unchanged. Actual eligible stock intervals pin
the center and adjacent raw columns, preserving the same six raw
state reads and exactly one original discard draw for matched targets
when probability is below one. Probability one draws no discard RNG.
Writes still call the existing `FeatureRegion.direct` section owner
and retain its exact ownership/count checks.

The path requires the same verified facts, existing detached stock
held bodies, ordinary Xoroshiro worldgen random, standard bounded
level and an already-held expanded rectangle. Inline/equal/custom,
wide, saved/imposter, shared, restricted write, live, missing
neighborhood, legacy random and unsupported rules keep the original
scalar owner. Each interval independently retains the existing
`directOreColumn` gate; any failure resumes the original interval path.
No new placement, outside-region, storage or write authority is added.

## Native actual authored proof

`stock_discard_ore_columns_fixture.calx` asserts the native actual
configured ore metadata is non-pure, no-air and four-target, then
runs all seven authored placements on actual native reach-one
regions. Four terrain profiles contain ordinary stone/deepslate/tuff,
exposed air/cave-air/water faces, a mostly empty band, and entirely
air/cave-air. Nine locations per profile cross signed seams, the
height-specific tuff threshold and world/section limits.

All 252 native and Java stock/unchanged inline placements match
(121 positive, 131 negative), including the result and following
RNG value of every placement. Final 28 nine-column region receipts
match all 8,257,536 raw block IDs per path, 2,016 section counts,
postprocessing marks and both scheduled queues; 801 edited states.
The exact direct transcript SHA-256 is
`1ce7f3995532fa72a97ca9d0ff84350f69cdd9cc5385a48ceaa24b364d6f6384`.
The Java test also independently compares 1,589,280 rule decisions
against the pinned tags at both height bounds and the surrounding
heights over every stock state, and checks original ownership and
legacy/random fallbacks.

Actual natural Overworld seed42(0,1), structures disabled, generates
7 coal, 29 deepslate diamond, 30 deepslate gold and 28 deepslate lapis
ore cells. All 98,304 block and block biome IDs each, heightmaps,
postprocessing, scheduled queues, starts/references, block-entity
rows, DataVersion, Y position, LastUpdate and InhabitedTime match.
Native 60,255-byte and Java 76,787-byte FULL bodies are each
physically saved and reopened cold; they have different lighting
stages, so the whole raw bodies are not asserted equal.

Sealed native receipt: 23,790-byte transcript SHA-256
`62c085ad9e3beef25dc397f3b1716869e04f005bf1858dc61a0383bf6118e1cd`;
raw FULL SHA-256
`a7f881d5f387c1ecb43569882c04d8aa75e36737981073ddf503c10769da9330`.

The previous `StockOreColumnsTest` still produces the exact prior
210-placement, 9,312-edit, 152,424-byte transcript SHA-256
`6d990b3c0f5a7fe0bfaef71c0ee6d6f875897a5e5000304125e9f8931cb40575`.
The old `OreVeinKernelTest` still has its pre-existing null-facts
`StockFeatureCatalog` fixture failure; it was reproduced without
this candidate, not silently counted as a pass.

Run `StockDiscardOreColumnsTest` with `CALCITE_TEST_PLAY_ASSETS`.
The reference module can be copied into `src/test`, built with
the pinned Calx compiler and passed to
`reproduce-stock-discard-ore-columns.py --classpath <classes-and-resources>
--native <compiled-fixture> --assets <stock-assets>`. Each native
and Java physical body is independently read and verified. The test
also supports `java-only` for independent direct output during native
compilation and `full <witness-folder>` for the actual FULL check.

## Scoped A/B

A sample runs 1,792 actual configured ore placements (seven families,
four actual terrain profiles, 64 varied positions and RNGs per held
region). Fresh region/random/position setup, final block and count
hashes are outside the timed interval. The original equal inline
configuration uses its unchanged generic scalar path; the named
stock candidate uses the new interval owner. Twenty alternating
warmups, five alternating pairs in each of three fresh JDK21 JVMs,
fixed 700 MiB heap and CPU7 affinity. Every pair has the same
state/count/result/RNG hash `bfcae51d5b074283`.

| scoped measure, pooled median | scalar | stock interval |
| --- | ---: | ---: |
| wall | 3.304 ms | 1.697 ms |
| thread CPU | 3.334 ms | 1.718 ms |
| thread allocation | 385,656 B | 21,024 B |
| dense CPU | 1.010 ms | 0.670 ms |
| exposed CPU | 0.755 ms | 0.632 ms |
| partly empty band CPU | 0.765 ms | 0.225 ms |
| all-air CPU | 0.547 ms | 0.125 ms |

All 15 overall wall, CPU and allocation pairs favor the candidate;
each fork median also favors it. The dense/band profiles favor it in
15/15 pairs, exposed 12/15 and all-air 14/15. 1.95x wall, 1.94x CPU,
94.55% fewer allocated bytes for this **discarded ore placement**
scope only. The admitted ordinary stock default takes the proven
path; this is not a whole-generation throughput or Calx-vs-Java
server performance claim.
