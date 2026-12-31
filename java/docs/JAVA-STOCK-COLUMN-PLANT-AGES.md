# stock local column plant ages

Native `grow_cactus` and `grow_cane` in
`src/world/random_ticks.calx` use flags260 for hidden same-block age
increments and age-15 resets. The original Java column-plant owner
substituted flags0 for these edits. The corrected owner uses the
actual held source and native flags through a dedicated stock
same-block age operation. Only an ordinary cactus/cane increment or
15→0 reset at the current writable FULL cell is admitted. The
ordinary generic replacement flags restriction stays unchanged.
New heads and cactus flowers still use the existing flags3 path.
No growth target, drop, fluid behavior or authority is added.

The column height and cactus flower viability now retain the native
read order: cane reads its complete contiguous column, cactus stops
at height three only at age fifteen; the would-be flower's support
reads north/east/south/west, then its below block, then the liquid
exclusion above. The cactus survival operation is shared with the
existing scheduled support recheck. The existing cane soil/adjacency
owner remains unchanged. A primitive pinned age-state index replaces
the per-tick linear age searches.

`reproduce-stock-column-plant.py` compiles the exact pinned native
cactus/cane random ticks and cactus support branch with official
registry facts and a local plot. It is a source decision/ordered-read
witness, not a whole native Level execution. The sealed fixture
`stock-column-plant-native.tsv.gz` has raw SHA-256
`245062a638ee10c72ee973ec79d6e4ffe7459159623454186196c6a661ea0100`.

The native source matrix verifies 1,525 decisions, 7,879 coordinate
reads in native order, and 1,222 exact flag/state writes (1,184
hidden flags260 ages, 24 flowers and 14 new heads). The ordinary
same-block transition matrix checks all 1,156 pairs of stock column
states plus flower/air controls with no other age edit admitted.

The actual local selected dry fixture runs 54 cactus/cane ticks
through held FULL Anvil columns: 25 changed decisions, 32 exact
physical flag/state writes (25 hidden ages, three flowers, four new
heads). Four unrelated-state, stale-source, unheld and generic-flags
refusals leave the current physical state and RNG unchanged. Cane's
dry fixture uses its existing frosted-ice adjacency support, not
a new water rule. All checked cells reopen with exact saved states.

The existing production-local `LiveColumnPlantsTest` regression
passes unchanged, including inclusive flower chance, hidden packet
suppression, scheduled support recheck, existing frosted/waterlogged
support and ordinary/suppressed loot persistence.
