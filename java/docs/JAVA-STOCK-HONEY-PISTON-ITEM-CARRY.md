# Stock moving honey surface: ordinary item carry

The native moving-piston owner calls `Entities.piston_push` in the swept collision phase, then the sticky surface phase. For a horizontal moving honey block, the latter selects a body on top of the honey collision shape (`1/16..15/16` horizontally, height `15/16`) with its center in the full sticky area. Native `Body.piston_limit` caps the retained displacement per axis and turn to 0.51, including repeated calls. Collision-phase bodies are outside this Java slice.

The Java owner admits only the existing canonical, isolated ordinary item, already admitted as a resting stock item and grounded by its actual own live tick. The item and moving source must be held in the same FULL column, in the existing passive dry world with no rain. The existing moving-piston block state, facing, local coordinates, exact Name-form honey row and progress (+0 or 0.5) must agree. The complete swept held shell permits air/inert full cubes and the single verified source. The item must stand on the actual inset honey surface and not intersect the collision phase. Unsupported entity families, additional residents, opaque rows, other moving sources, fluids, hazards, pending effects, changed stacks and ambiguous movement remain refused. This is not a new admission path, moving-row codec, native read-cache, player, combat or general sticky-piston claim. The existing generic stone/dirt piston and downward fall owner is unchanged.

## Evidence

The reference script checks the exact native source hashes and invokes the actual native `ItemEntity.loaded`, own `tick_next`, `Entities.piston_push`, and `Body.piston_limit` owners. Its fixture has 48 physical source scenes (four horizontal facings, extending/retracting, two progress values): 16 carried, 16 airborne refusals, 16 outside-center refusals. Another 16 sequences cover retained limit and next-turn reset. Raw positions, velocities, fall distance, ground state, age, pickup delay, RNG and retained piston deltas are compared. The Java physical test executes real held scheduled moving-block ticks, proves ordinary landing first, verifies all 48 scenes and 16 limit sequences, checks no duplicate carry or effects on the next moving-block tick, and cold-reopens all 16 positive item saves. Two additional physical controls refuse an opaque row and multiple items. The existing ordinary stone downward-push/farmland fall regression also passes.

The 64-row reference has SHA-256 `5d312ebc585683cff77fa0827c704f1ee9603ab9d6d3783891f8d0d1ad050a51`. Reproduce with the pinned native compiler d41d6e11:

```sh
python3 java/tools/reference/reproduce_stock_honey_piston_item.py . /tmp/stock-honey-piston-item.calx
/path/to/pinned-calx run --stdin src/test/stock_honey_piston_item.calx < /tmp/stock-honey-piston-item.calx > /tmp/honey.tsv
sha256sum /tmp/honey.tsv
```

Tests: `StockHoneyPistonItemOwnerTest`, `StockPistonItemFallOwnerTest`.
