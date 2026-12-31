# stock local leaf distance lifecycle

The pinned native `LeavesBlock` distance and random-tick fast flags now
have one primitive local Java state table. It compiles the existing
stock 14 leaf and 48 support-log block types from the 26.4.1 registry,
including the mixed-radix distance property stride, persistent flag and
waterlogged flag. Its exact stock support classification is the native
`prevents_nearby_leaf_decay` tag. For ordinary blocks the fallback
distance remains seven; the support distance remains zero. Runtime
shape notices, one-tick distance scheduling, scheduled distance writes
and the existing natural-decay selector no longer parse property
strings, decode state NBT, or allocate property maps.

The scheduled owner reads down, up, north, south, west and east in the
native order and stops at distance one, writes the translated state
with the existing flags3 only when distance changes, and keeps the
existing native duplicate/stale queue behavior. Shape notifications
retain the exact neighbor-distance scheduling rule and existing wet
flag scheduling. Random decay remains solely the previously owned
nonpersistent distance-seven selector. No generation, new feature or
tree placement, new loot/actor/water behavior or permission changes are
introduced.

`reproduce-stock-leaf-lifecycle.py` uses the official registry, native
`RandomTicks.new` / decay fast flags and `leaf_distance` function,
and compiles the exact native leaf shape and scheduled-distance
source branches in a bounded local neighborhood. This is a native
state/decision source witness, not a whole server execution. Raw fixture
`stock-leaf-lifecycle-native.tsv.gz` SHA-256
`562c422fff9c6def716be474aa3c32994eb646a68bdef17f0d2c2ef2568eb16a`.

The Java corpus checks all 37,840 native state classifications, all
392 leaf states, 144 support states and 28 random-decay states, with
2,744 distance projections, 3,528 shape scheduling decisions, 3,136
scheduled distance decisions, 12,936 ordered native reads and 2,688
changed projected states.

The actual dry held FULL support fixture runs a seven-cell heterogeneous
leaf line across an Anvil column seam. It adds, removes and restores
one ordinary local support block, consumes 39 actual due ticks with
24 physical flags3 distance writes, 15 unchanged ticks including a
stale changed-type row, and verifies each selected distance decision
against the native source calculation. Four real pending queue rows
survive two mid-wave cold reopens; final leaf palettes and empty queues
match. Six natural-decay selector receipts are confirmed without any RNG
draw or simulated loot: the test callback observes selection only;
the existing production removal owner is not replaced.

The existing production-local `StockLeafDecayTest` regression also
passes unchanged (dry and waterlogged ordinary decay, suppressed and
normal drops, saved terrain and entities). This patch does not change
that removal or loot owner.
