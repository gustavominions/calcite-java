# stock live mature tree growth

The vanilla-only random-tick owner now handles mature ordinary saplings
whose configured feature has a checked dry live placement. It uses the
actual level random stream: the native one-in-seven attempt, weighted
mega-tree selection before the four possible 2x2 corners (north-west
chosen in source order), and ordinary weighted tree selection. The nine
admitted stock feature definitions are oak, fancy oak, birch, spruce,
jungle_tree_no_vine, acacia, cherry, dark oak, and pale_oak_bonemeal.
The last two retain the native four-plant removal and restoration order,
even when the selected mature sapling is the south-east one.

The stock `TreeDecoration` is reused, not replaced by a new approximate
tree algorithm. An owner-confined plan borrows only the nine already held
FULL columns; the 25 x 26 x 25 dry shape window is copied to an isolated
section-aligned image. Reads and writes outside the window, arbitrary
feature height/biome lookups, nonsterile states, block-entity positions,
unknown sources, custom facts, decorators and root placers are refused.
The plan records the actual tree setters with flags 19 and the deferred
ordered edge faces instead of running detached shape handling. The
authoritative owner rechecks all before-images, commits the private
verified RNG cut into the existing level stream, removes the real
sapling(s) with flags 818, performs every actual changed tree block in
journal order, restores the exact old sapling stages with flags 260 on
the native blocked-feature outcome, and applies the deferred live face
pairs after placement. Those pairs feed the ordinary saved leaf tick
scheduler. Generic block-write flags and player/guest placement gates
are unchanged. The held bounds are intentionally conservative; unsupported
corridors, positive flower/beehive variants, decorated mega spruce/pine/
jungle, poplar/mangrove, and arbitrary live feature placement are not
admitted. This does not implement native plugin growth veto callbacks,
dynamic terrain shape effects, unheld demand, or whole-world feature
transaction/replay parity.

Native `stock_live_tree_fixture.calx` reads authenticated Mojang registry
facts and the exact verified 26.4.1 configured tree and provider definitions
from the stock feature export. The executed pinned Calx code calls
`world.trees.tree_for`, `worldgen.trees.grow` and `finish` on real native
live `RegionChunk` bodies, with the native live-placement journal and
deferred shape. It then calls native `update_edges` on the final sterile
region to collect the source's scheduled-leaf tick receipts. This is not
an execution of the complete native network/Level loop. The 108 cases
(54 successful tree placements, 54 obstructed cases) reproduce raw
SHA-256 4d0b6c7c1d12f4dcc8b3193432c6c1fdda1cc0fd8a209a5e66593c41492adb05;
the fixture is stored as `stock-live-tree-native.tsv.gz`. The Java
planner compares all 15,359 ordered native flags-19 writes, 13,048 exact
deferred edge faces, success and final level RNG. The physical
`StockLiveTreePlacementTest` covers each admitted feature ID: eighteen
real Java mature random-tick turns, nine growths and nine restoration
paths, 2,632 physical changed-state publications, 872 native leaf ticks
checked in authentic reopened Anvil queues, and nine rejected sterile
windows leaving both physical state and RNG unchanged. Cross-column
cherry and south-east mega-sapling selection are included.
