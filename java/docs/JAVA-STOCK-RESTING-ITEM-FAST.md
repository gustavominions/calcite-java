# Native centered ordinary resting item fast turn

Calx `world/item_entity.calx`'s `ItemEntity.tick_moving` checks the prior ordinary dry/grounded body and `Body.last_moves_still`, then a centered plain full-collision floor, empty feet space, no projecting shape, default speed and no bounce. The whole accepted turn advances gravity on three skipped movement ticks, or clips horizontal motion and applies f32 ground friction on the fourth (with the native velocity and displacement thresholds). `Entities.tick_next` and `ItemEntity.tick_after` retain the merge cadence, age, pickup delay and removal order.

Java now executes this source branch directly instead of doing general fluid/escape/collision/support work and retrospectively establishing the same native chunk-read receipt. It keeps the existing canonical ordinary-item admission and prior actual native support/movement receipt. The boundary is narrower than native: stable passive stock world with no players or rain, no pending fall/piston/lid/stuck/portal/inside effect, no neighboring merge candidate or opaque resident, actual same-column held swept shell, uniform ordinary full floor and only air above it. The existing body RNG can remain retained but is never drawn by the proved collision-empty branch. Existing positive FULL cache identity is checked without mutation; the same actual one-column native look receipt is committed once. Stale/missing/negative holder or cache entries use the unchanged general owner. Both paths then share the original dirty/save, merge, age, second-fluid and ground-event tail. No broader body admission, cache authority, actor, external interface or imperfect-shape shortcut is added.

## Native and physical evidence

The source-hash-checked script invokes native `Entities.tick_next` with actual item loading, moving and after-tick logic on the ordinary fixture. It produces 1,152 rows (four native IDs, centered stationary/sliding/outside-center, continuous or cold at turn 17, 48 turns), SHA-256 `e6d88e0f73a276f07a316164320a65d255ce5955c64676b4c36b8455c70ada0f`.

`StockRestingItemFastOwnerTest` verifies the actual Java held FULL terrain and physical entity Anvil owner: 24 routes, 12 cold reloads, raw position/velocity/fall and each turn's retained body RNG, ground state, age, pickup delay and landing receipts. There are 462 direct accepted turns. Outside-center, mixed row and absent prior FULL cache controls take the unchanged path. The unmodified baseline and candidate produce the same 1,152 native rows and read/pending-cache trace digest `698324b8ff4b215fda6eedcb0efbca46d2345780dc82f346167570a21389d1e6`. Existing `StockItemRestFallOwnerTest`, `StockItemMergeOrderOwnerTest` and `StockPistonItemFallOwnerTest` remain green.

Reproduce native with the pinned d41d6e11 compiler:

```sh
python3 java/tools/reference/reproduce_stock_resting_item_fast.py . /tmp/stock-resting-item-fast.calx
/path/to/pinned-calx run --stdin src/test/stock_resting_item_fast.calx < /tmp/stock-resting-item-fast.calx > /tmp/stock-resting-item-fast.tsv
sha256sum /tmp/stock-resting-item-fast.tsv
```

## Scoped A/B

16 physically admitted resting items, JDK 21, CPU 8 affinity, four fresh interleaved JVMs A/B/B/A, 1,800 warmup turns, ten measured 200-turn batches each. The benchmark uses ordinary item-owner ticks, with 32,000 actual direct receipts in each B fork. Every fork produced the identical actual saved NBT + cache state digest `12104183076678be3849ba0e4be2922d5401e61487dc11255bb3a32ffc4d7f72`.

Median of fork medians, per 200-turn batch:

| | baseline | direct |
|---|---:|---:|
| wall | 121.911 ms | 64.450 ms |
| thread CPU | 47.037 ms | 27.875 ms |
| thread allocation | 38.677 MB | 18.665 MB |

1.89x elapsed, 1.69x CPU, 51.74% less allocation for this isolated ordinary item owner. An initial independently interleaved three-pair run with shorter warmup also favored the direct path on all fork medians (1.59x elapsed, 1.88x CPU and 55.06% less allocation). These are Java-vs-Java local measurements, not whole-server or Java-vs-Calx performance claims. The reproducible benchmark is `StockRestingItemFastOwnerTest --bench`, and the baseline reference uses the same harness with the original owner classes.
