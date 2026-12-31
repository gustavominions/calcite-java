# Native flat stock placement plan

The placement-plan comparison owner ports the 15 opcodes and generic pause
from `compile_flat_placement`, `place_placed` and `place_step`
(`src/worldgen/features.calx`, `src/worldgen/features_fast.calx`).
The decoded opcode/payload columns are immutable. Execution retains x/y/z
and the next modifier in locals, fuses the upstream square/heightmap pair,
and maintains a compact caller-owned repeat frame for each pending count:
position, next modifier and remaining repeat count. It resumes generic
modifiers in depth-first output order and uses the live RNG at every step.
All existing Java placement-budget checks remain, including those on
individual leaf visits. The named/registered biome context is unchanged.

This is a Java executor using the existing Java decoded integer, height and
predicate owners, not a port of the separate native flat-predicate pointer
program or direct palette readers. Unsupported integer/height/predicate
shapes retain opcode zero and the existing generic implementation. Constant
offsets are distinguished from equal-ended random providers (which still
draw). The native water-depth opcode reads floor before surface.

The lane is **explicitly opt-in**, through the package-private detached
`FeatureRegion.withNativePlacementPlan()` comparison owner, applying to
nested placements in the same region. It is used only with the same stock
facts, a worldgen Xoroshiro source and a compiled stock plan. The ordinary,
retained, legacy, selected/custom, and live-tree routes retain the existing
scalar owner by default. No storage, plugin, registry, biome, or write
authority has changed. The original scalar callbacks are stored separately
and default dispatch does not invoke the encoded wrappers.

## Independent source and execution evidence

`java/tools/reference/stock_flat_placement_plan.calx` runs Calx's actual
catalog, native compiler and `place_placed` under the release compiler
`d41d6e119a66983359184bdde464281da7c4debb` and the pinned 26.4.1 jar.
The checked-in 1,154-line transcript
`native-stock-flat-placement-plan.tsv` has SHA-256
`6586b455f8b47361bafc27095fecb769278d77fda77e6b30a355fbf9215a6d51`.

All 299 official named placed roots were compiled: 245 have flat plans, 54
do not, and the flat plans include 1,235 opcode slots (51 generic pauses).
The Java test compares every official opcode array to Calx's output.
Thirty detached explicit control placements use 10 chains and three seeds,
including every opcode, generic mixed chains, constant/uniform/biased/
clamped/trapezoid heights and offsets, the native fast-region gate,
depth-first RNG after a weighted provider write, and the large repeat case.
These are authored control chains, not additional named vanilla features.
Results: 27 successes, three no-output results, 765 edits, all 4,423,680 states
and 30 RNG sentinels exact, nine physically saved and cold-reopened FULL
columns. Existing unregistered-biome and placement-budget rejections hold.

`StockNamedProviderCatalogTest native-plan` compares the actual ordinary
stock decorator and jigsaw feature-pool owners in the same JVM, first
scalar and then opt-in, including nested feature lookups. Both raw FULL
payloads and complete nine-column traces matched:

| Biome / seed | FULL bytes | SHA-256 of nine-column trace |
|---|---:|---|
| old_growth_pine_taiga / 5 | 35,276 | `70f410ae40b70b6c6dd0bf6ddb40ac1a8f3f44b9d0b02024fce42df98f62220e` |
| flower_forest / 12 | 29,882 | `411e45e355317a04cdab71406220c14463c346b836a68dec0426077a1ef8eda3` |

`StockLayerPlacementTest --native-plan` additionally compares the 12 actual
stock Nether layer placements against the sealed native 53,312-byte
transcript (3,323 edits). This covers count-on-every-layer, the generic
pause, real named stock plant builders, and high/dry regions. Fifteen
existing focused stock/custom regressions also passed when checking the
initial executor; the final explicit lane is validated by the above
independent transcript and real decoration/layer cuts.

## Scope and measured tradeoff

`java/tools/bench-flat-placement/Place.java` measures the actual official
flower_plain, patch_grass_plain, and wildflowers_meadow roots, 48 placements
per batch, five warmup / five measured batches, three fresh forks per lane
in A/B/B/A/A/B order on CPU 7. Setup, opt-in, RNG/full-state hashes and
region construction are outside the measured interval. All six forks
returned the same 240 positive placements and result hash
`3308018279023641747`.

The final explicit lane reduces median thread allocation from 12,417,120
to 11,397,368 bytes (-8.21%), but timing was unfavorable: median wall
33.734 to 39.146 ms and thread CPU 7.867 to 11.960 ms in the shared VM.
No performance improvement is claimed and the lane does not replace scalar
generation. This component proof is not whole-server playability or a
whole-reference revision closure.
