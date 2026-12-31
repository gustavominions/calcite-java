# Dry local shape projection

The existing stock shape owners for stairs, fences, panes/bars, huge mushrooms and snowy ground no longer construct a duplicate property map and NBT compound just to change one dry local value. They use the already pinned typed stock state codec, with the native `Prop.set` mixed-radix update: replace one digit of the existing state ID, preserving its type and all other properties. The shape decision, neighbor reads, scheduling, update flags, editor and publication remain the existing owner. The wet stair/fence/pane paths and unknown-schema fallback still use the original property path. No new state authority or source coverage is claimed.

## Reference

`reproduce_stock_dry_shape_projection.py` extracts the five actual native `shape_as` branches and the actual stairs and connection helpers from the checked native source. It checks the hashes of `worldgen/shapes.calx`, `worldgen/survive.calx`, `worldgen/facts.calx` and `world/states.calx`, plus the stock jar's snow tag. The fixture uses real native Facts, Prop.set, sturdy_face, stairs_shape and ordinary air/stone geometry. Its held world adapter rejects scheduling and nonlocal effects. It is not a full native Level, or an expansion of native gate, water or dynamic geometry ownership.

On pinned Calx compiler `d41d6e11`:

| native shape | dry states | rows | changed IDs |
|---|---:|---:|---:|
| stairs, five shapes + vertical retention | 4,080 | 28,560 | 16,320 |
| fences, air/full inert stone | 224 | 2,688 | 896 |
| panes/bars, air/full inert stone | 416 | 4,992 | 1,664 |
| huge mushrooms, same kind or air | 192 | 2,304 | 576 |
| snowy ground, authored snow tag or air | 6 | 144 | 12 |
| total | 4,918 | 38,688 | 19,468 |

The native TSV SHA-256 is `0992911d68a2bd6f34602e558179cb9fa320cde2021b2aa61307ee984a52438c`. `StockDryShapeProjectionTest` reproduces the complete ordered state-ID matrix in Java, including the former NBT projection on each changed or unchanged property target. The physical fixture observes 24 actual flags-2 changes across all three snowy ground and three huge mushroom types, including all six mushroom faces; 18 subsequent removals retain the hidden face. Actual held FULL editor and cold Anvil states match, with no extra timers, items, effects or RNG draws. Existing stair/fence/pane owner regressions exercise their real held shape decisions including the retained old wet behavior.

From the checkout root:

```sh
python3 java/tools/reference/reproduce_stock_dry_shape_projection.py . /tmp/dry-shapes.calx /path/to/server-26.4.1.jar
/path/to/pinned-calx run --stdin src/test/stock_dry_shape_projection.calx < /tmp/dry-shapes.calx > /tmp/dry-shapes.tsv
sha256sum /tmp/dry-shapes.tsv
```

## Scoped kernel benchmark

The standalone test's `--bench` mode compares the former warmed immutable property description, no-op check and exact NBT reconstruction against the current typed projection. Both process the same 26,696 property decisions (including no-ops) over eight sweeps per measured sample and verify the same result hash `3652336205458446416`. Four warmup rounds of four sweeps per implementation, then ABBAABBA. Three fresh JDK 21 JVMs, `-Xms128m -Xmx128m -XX:-UsePerfData`, pinned CPU 8. Wall and current-thread CPU medians per fork in ms:

| fork | old wall | typed wall | old CPU | typed CPU |
|---|---:|---:|---:|---:|
| 1 | 344.279 | 34.987 | 328.401 | 28.636 |
| 2 | 106.520 | 13.196 | 102.651 | 12.491 |
| 3 | 91.072 | 10.098 | 87.294 | 10.121 |
| median of medians | 106.520 | 13.196 | 102.651 | 12.491 |

All three forks favor the typed implementation in both wall and CPU time. The first fork had substantial environmental contention/JIT timing variation, so retain per-fork data. Measured current-thread allocation was 253,623,552 bytes versus zero in each 213,568-projection sample. The scoped Java-to-Java kernel improvement is 8.07x wall and 8.22x CPU at the median of medians. This excludes chunk access, neighbors, tick scheduling, actual editor/save and full server processing; it is not an end-to-end Calx performance claim.
