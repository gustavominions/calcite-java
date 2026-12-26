# Cartography: actual partial clone quick-move

Native `cartography_quick_move` calls the existing result take logic
whenever `move_to` transfers anything, not only when the complete
two-map clone fits. For the ordinary clone of an actual saved stock map
and an empty map, a compatible destination with room for just one
copy accepts that copy. The station then consumes one of each input and
refreshes the result from the remaining inputs. It does not retain
the untransferred copy as a separate free result. A genuinely full
destination leaves both inputs and its current result untouched.

The Java ordinary cartography station uses its existing reverse
inventory move and actual committed take for this case, without a
whole-copy preflight fence. Its server-only postprocess path still
retains a newly made result when it fits nowhere, and the existing
cursor, sound, ID and target-receipt rules remain. No creative,
throw/hotbar result authority, new recipient or new map ID is added.

`StockCartographyCloneOwnerTest` adds actual partial cases for classic
filled_map and woodland_mansion_map, each from a real player and map
save into an actual FULL Anvil cartography table. At the capacity cut
a stack of 63 becomes 64, the two input counts become one each, and
the new preview is two copies. A true full retry has no effect. When
the fixture restores an empty destination, the remaining pair of
inputs produces two copies, not four or a duplicated leftover. The
two takes in one real game tick cause only the first registered
cartography sound. The actual carrier receives the ordinary same-ID
locked map packet with its previously proven exact target. The later
whole cursor/close path returns only the remaining input and cursor.
The source map and ID index are byte-unchanged; no fresh ID is created.

The native `stock_cartography_partial_clone_fixture.calx` uses actual
`Menu.click`, `move_to`, the native item codecs and Charted effects,
the native sound packet and `MapData.tick_carried_by`/`update_for`.
Compare stdout with the Java clone test's `--native-partial` output:
20 lines, 67,610 bytes, SHA-256
`49c8d1a1a5fb7ed41b518437ec3fc3d9e4dc49a6a24637ab3bbefeac823a3056`.
The classic-only and all-variant complete clone native witnesses
remain byte-identical.
