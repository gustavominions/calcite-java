# Positioned crafting-grid scan

Calx `0a957126`, `world/crafting.calx Input.of/shaped/shapeless/assign`:
find the occupied bounding box once, check shaped dimensions/count, and
match its cells mirrored or ordinary. Shapeless uses Kuhn's augmenting
paths over the ingredient/slot graph. Native scan chooses the registry's
first eligible match before checking the player's recipe-book gate.

Java previously rescanned the ordinary list at every preview, allocating
a used-slot array for each shape placement/mirror, and recursively trying
shapeless permutations. The verified catalog now shares an immutable
geometry/count candidate plan. Candidates retain their original order.
Each preview reads only the result/grid slots, the used set is a bit mask,
and each shapeless ingredient/stack edge is tested at most once before
augmenting. Full take/overflow operations still snapshot the entire
inventory. The known registry matcher, dynamic recipe fallback, owner
eligibility/limited-crafting gate, receipts, consumption and remainders
stay in their original paths. Legacy generic padded shapes retain their
old fit/translation behavior. No global mutable recipe cache, new recipes,
or plugin/guest/ABI changes are introduced.

`stock_crafting_grid_fixture.calx` uses actual pinned native
`Input.of/find/made_by` on 32 grid vectors. Java checks these through real
player and table menus, actual recipe identity/used-grid receipts, and
two cold player inventory images. The adversarial assignment test adds
864 independent exhaustive-reference graph checks and the nine-slot
Hall-deficient case completes with at most 81 ingredient tests. Six
existing suites passed: StockCraftRepeatTest, StockDecoratedPotTest,
StockBannerCopyTest, LiveLimitedCraftingOwnerTest, StockCraftStatisticsTest,
StockCraftRemainderOrderTest.

## Scoped actual menu A/B

`StockCraftScanPlanTest --bench` (CALCITE_TEST_PLAY_ASSETS=pinned assets):
real stock inventory `commandGridChanged` and packet sink, 20 two-by-two
source grids (ordinary results and misses), one owner, unchanged assertions
and packet CRC. Java 21.0.13.1, CPU affinity 6, `-Xmx768m
-XX:ActiveProcessorCount=1`. Baseline old matcher vs new matcher, independent
JVMs in A/B/B/A/A/B order; 8,000 warm-up operations then five 4,000-operation
rounds. Each row is its five-round median, all CRC32C 1618a523.

| fork | elapsed µs/op | thread CPU µs/op | process CPU µs/op | allocated bytes/op |
| --- | ---: | ---: | ---: | ---: |
| A | 36.703 | 17.482 | 35.000 | 20633.080 |
| B | 10.931 | 4.602 | 12.500 | 4353.550 |
| B | 13.452 | 6.899 | 15.000 | 4702.720 |
| A | 24.887 | 10.999 | 25.000 | 20486.000 |
| A | 42.154 | 19.409 | 42.500 | 20048.124 |
| B | 16.636 | 7.577 | 15.000 | 4901.676 |
| A median | 36.703 | 17.482 | 35.000 | 20486.000 |
| B median | 13.452 | 6.899 | 15.000 | 4702.720 |

This is 2.73x elapsed, 2.53x thread CPU, 2.33x process CPU, 77.0% fewer
allocations for **this menu path only**. A preliminary 2,000-warmup run's
wall medians were 34.252 and 34.365 µs/op on the concurrently busy VM;
allocation remained approximately 75% lower. The longer warmup plus CPU
metrics isolates a real reduction in work without cherry-picking that
earlier noisy elapsed result. This is not a whole-server TPS or Java vs
Calx performance result. The native 32-row output fixture is SHA-256
`67955c234cd48a17c2b0f893310dc906a6e6ff25b69c34112ac1ee8ee1cdeb61`.
