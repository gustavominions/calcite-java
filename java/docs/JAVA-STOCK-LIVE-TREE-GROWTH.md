# stock live mature tree growth

The vanilla-only random-tick owner now handles mature ordinary saplings
whose configured feature has a checked dry live placement. It uses the
actual level random stream: the native one-in-seven attempt, weighted
mega-tree selection before the four possible 2x2 corners (north-west
chosen in source order), and ordinary weighted tree selection. The twelve
admitted stock feature definitions are oak, fancy oak, birch, spruce,
jungle_tree_no_vine, acacia, cherry, dark oak, pale_oak_bonemeal, and the
red, orange and yellow poplars. Dark and pale oak retain the native
four-plant removal and restoration order, even when the selected mature sapling is the south-east one.

The stock `TreeDecoration` is reused, not replaced by a new approximate
tree algorithm. An owner-confined plan borrows only the nine already held
FULL columns; the 25 x 26 x 25 dry shape window is copied to an isolated
section-aligned image. Reads and writes outside the window, arbitrary
feature height/biome lookups, nonsterile states, block-entity positions,
unknown sources, custom facts, root placers and decorators other than
the exact single stock poplar shelf_mushroom definition are refused.
The plan records the actual tree setters with flags 19 and the deferred
ordered edge faces instead of running detached shape handling. The
authoritative owner rechecks all before-images, commits the private
verified RNG cut into the existing level stream, removes the real
sapling(s) with flags 818, performs every actual changed tree block in
journal order, restores the exact old sapling stages with flags 260 on
the native blocked-feature outcome, and applies the deferred live face
pairs after placement. Those pairs feed the ordinary saved leaf tick
scheduler and existing shelf-mushroom support shape. Poplar selection
draws exactly one of its three color variants; the reused authored
decorator retains its own 40% probability, ordered log reads, facing
and age draws. Before commit, every planned shelf is checked against
its final held full poplar-log support, including the existing sturdy
face test. No independent placement, drop, or dynamic decorator is
added. Generic block-write flags and player/guest placement gates
are unchanged. The held bounds are intentionally conservative; unsupported
corridors, positive flower/beehive variants, decorated mega spruce/pine/
jungle, mangrove, and arbitrary live feature placement are not
admitted. This does not implement native plugin growth veto callbacks,
dynamic terrain shape effects, unheld demand, or whole-world feature
transaction/replay parity.

Native `stock_live_tree_fixture.calx` reads authenticated Mojang registry
facts and the exact verified 26.4.1 configured tree and provider definitions
from the stock feature export. The executed pinned Calx code calls
`world.trees.tree_for`, `worldgen.trees.grow`, the stock shelf decorator,
and `finish` on real native live `RegionChunk` bodies, with the native live-placement journal and
deferred shape. It then calls native `update_edges` on the final sterile
region to collect the source's scheduled-leaf tick receipts. This is not
an execution of the complete native network/Level loop. The 180 cases
(90 successful tree placements, 90 obstructed cases, including 72
additional poplar scenes) reproduce raw
SHA-256 5408579f221174ebafdbc47a83573712a271ce802a29f63b9dc3b0f7b3506304;
the fixture is stored as `stock-live-tree-native.tsv.gz`. The Java
planner compares all 33,014 ordered native flags-19 writes, 25,928 exact
deferred edge faces, 20 attached shelf placements, success and final
level RNG. The original 108 cases are preserved byte-for-byte as a
prefix. The physical `StockLiveTreePlacementTest` covers each admitted feature ID: 27
real Java mature random-tick turns, 15 growths and 12 restoration
paths, 5,455 physical changed-state publications, 1,636 native leaf ticks
and four attached shelves checked in authentic reopened Anvil queues and
palettes, and 15 rejected sterile windows leaving both physical state and
RNG unchanged. All three poplar colors have both decorated and
undecorated positive placements. Cross-column
cherry and south-east mega-sapling selection are included.
