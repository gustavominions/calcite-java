# stock live mature tree growth

The vanilla-only random-tick owner now handles mature ordinary saplings
whose configured feature has a checked dry live placement. It uses the
actual level random stream: the native one-in-seven attempt, weighted
mega-tree selection before the four possible 2x2 corners (north-west
chosen in source order), and ordinary weighted tree selection. The fourteen
admitted stock feature definitions are oak, fancy oak, birch, spruce,
jungle_tree_no_vine, acacia, cherry, dark oak, pale_oak_bonemeal, and the
red, orange and yellow poplars, mega spruce and mega pine. Dark and pale
oak and the two giant spruce variants retain the native
four-plant removal and restoration order, even when the selected mature sapling is the south-east one.

The stock `TreeDecoration` is reused, not replaced by a new approximate
tree algorithm. An owner-confined plan borrows only the nine already held
FULL columns; the 25 x 26 x 25 dry shape window is copied to an isolated
section-aligned image. For the two giant spruce features only, the
vertical window reaches six below and 34 above the root (25 x 41 x 25);
the native height is at most 29, the crown up to 17, and the ground
decorator scans three below the lowest trunk position. The horizontal
and held-column bounds of every other feature stay unchanged. Reads and writes outside the window, arbitrary
feature height/biome lookups, nonsterile states, block-entity positions,
unknown sources, custom facts, root placers and decorators other than
the exact single stock poplar shelf_mushroom or giant spruce
alter_ground/podzol_beneath_tree definitions are refused.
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
added. Giant spruce and pine retain their native two-entry weighted
mega selection, four-plant source removal/rollback, and exact authored
ground decorator. Each podzol write must remain inside the native
root−4 through root+1 search range and replace only dry dirt/grass or
the same just-placed podzol. Terraced terrain can be changed only inside
that already-held sterile window; the native snow-face notices remain
ordinary block shape notifications. Generic block-write flags and
player/guest placement gates
are unchanged. The held bounds are intentionally conservative; unsupported
corridors, positive flower/beehive variants, decorated mega jungle, mangrove, and arbitrary live feature placement are not
admitted. This does not implement native plugin growth veto callbacks,
dynamic terrain shape effects, unheld demand, or whole-world feature
transaction/replay parity.

Native `stock_live_tree_fixture.calx` reads authenticated Mojang registry
facts and the exact verified 26.4.1 configured tree and provider definitions
from the stock feature export. The executed pinned Calx code calls
`world.trees.tree_for`, `worldgen.trees.grow`, the stock shelf/ground
decorators, and `finish` on real native live `RegionChunk` bodies, with the native live-placement journal and
deferred shape. It then calls native `update_edges` on the final sterile
region to collect the source's scheduled-leaf tick receipts. This is not
an execution of the complete native network/Level loop. The 254 cases
(140 successful tree placements and 114 obstructed cases) reproduce raw
SHA-256 f411756f4733267d96df1e7223ccc3764e8fd85434e1b0f8bc35783fd9f7e101;
the fixture is stored as `stock-live-tree-native.tsv.gz`. The Java
planner compares all 83,634 ordered native flags-19 writes, 64,948 exact
deferred edge faces, 20 attached shelf placements, 25,646 podzol write
attempts, success and final level RNG. The original 180 cases are
preserved byte-for-byte as a prefix. The added 74 giant spruce/pine
cases exercise the full native decorator, flat/terraced/blocked room
and two cross-column 2x2 source positions (north-west at 15,15). The physical `StockLiveTreePlacementTest` covers each admitted feature ID: 35
real Java mature random-tick turns, 21 growths and 14 restoration
paths, 9,787 physical changed-state publications, 2,698 native leaf ticks,
four attached shelves and 714 podzol changes checked in authentic
reopened Anvil queues and palettes, and 21 rejected sterile windows
leaving both physical state and RNG unchanged. Eight new giant cases
include the four physical source columns meeting at the selected
south-east sapling. All three poplar colors have both decorated and
undecorated positive placements. Cross-column
cherry and south-east mega-sapling selection are included.
