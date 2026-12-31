# Ordinary inert plain-shape dispatch

Native `Facts.is_plain_shape` is a compiled class fact: `BlockBehaviour`'s `updateShape` returns the old state without reading neighbors or scheduling effects. Native Level uses the fact before dispatching shape updates. The Java live block owner previously ran the entire active-shape predicate cascade even for common inert recipients.

This slice compiles a negative table from the authenticated stock facts, restricted to 192 explicitly ordinary dry air, stone, ore, brick, planks, wool, concrete, terracotta and glass material types. Each candidate must have the native `BlockBehaviour` shape class, no block entity or fluid, and either the ordinary air identity or full collision. The table is available only for the existing pinned stock shape catalog and pinned facts. The actual queued notice, ordering, update budget, neighbor callback and all shape decisions remain unchanged. No fallback, dynamic, contained-fluid, power, permission or interaction authority is added.

## Native and actual held evidence

`reproduce_stock_plain_shape_materials.py` checks the exact native Facts, shapes and Level source hashes and extracts the real `update_shape` early-return guard. The native fixture uses actual Facts and verifies all 250 selected state IDs, including dry/no block entity/no offset collision and SHAPE_NONE. The SHA-256 of the ordered native rows is `671c44be954ca7eded21e0e08317524b4d047f478772846851b641eef7a9e1ff`, with pinned compiler `d41d6e11`.

`StockPlainShapeMaterialsTest` reproduces that complete native table from the real authenticated stock facts and compares both actual Java live predicate paths for all 37,840 stock states; 33,387 active decisions remain unchanged and all 250 table hits are proven negatives. In held FULL chunks, 48 ordinary material recipient states retain their exact IDs without shape publications while six positive snowy, fence, pane and mushroom controls still emit the original flags-2 state changes. Cold Anvil preserves all 54 target states, no additional timers, RNG draws, loot or effects. No untested type is fast-classified.

```sh
python3 java/tools/reference/reproduce_stock_plain_shape_materials.py . /tmp/plain-shapes.calx
/path/to/pinned-calx run --stdin src/test/stock_plain_shape_materials.calx < /tmp/plain-shapes.calx > /tmp/plain-shapes.tsv
sha256sum /tmp/plain-shapes.tsv
```

## Scoped benchmark

The standalone test's `--bench` mode compares the actual existing `LiveBlockUpdates.needsShapeSlow` cascade against the current guarded `needsShape`, after warming the actual stock owner and checking all state decisions. The pure 250-state corpus contains only proved negative hits; the 333-state mixed corpus includes 83 unchanged fallback calls across eight ordinary shape/control types. Four alternating warmup rounds, then ABBAABBA with 160 sweeps per measured sample, pinned CPU 8, three fresh JDK 21 JVMs (`-Xms256m -Xmx512m -XX:-UsePerfData`). Wall, current-thread CPU and allocation counters are recorded independently; each result hash is verified. The mixed corpus is the more informative kernel comparison because the old positive and fallback paths still execute.

| mixed fork | old wall ms | guarded wall ms | old thread CPU ms | guarded thread CPU ms |
|---|---:|---:|---:|---:|
| 1 | 102.126 | 6.248 | 99.258 | 6.262 |
| 2 | 110.350 | 7.972 | 109.855 | 7.996 |
| 3 | 80.032 | 5.044 | 79.177 | 4.749 |
| median of medians | 102.126 | 6.248 | 99.258 | 6.262 |

All three forks favor the guarded predicate on the mixed corpus. Each mixed 53,280-decision sample gives the same result hash `6851386194148322816`; measured current-thread allocation is 43,993,600 versus 5,299,200 bytes (87.95% lower). The median-of-medians scoped mixed predicate gain is 16.35x wall and 15.85x thread CPU. Pure negative lookup samples allocate zero bytes instead of 38,694,400 bytes per 40,000 decisions; their sub-millisecond elapsed times are not a reliable estimate of any end-to-end speedup. These results omit actual world reads, queued notice processing, editor and saves, and cannot substantiate a full tick or Calx performance claim.
