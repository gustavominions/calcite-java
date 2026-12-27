# #1780 projected coordinate completion coverage

Native `command/dispatcher.calx` suggest_coordinates / coordinates_of
emits global or local completion prefixes only after validating the whole
2/3-axis candidate with its argument parser. The existing native-source
algorithm covers BlockPos, Vec3 (centered and uncentered have the same
syntax), ColumnPos and Vec2 (centered and uncentered). The actual S132
operator tree contains 16 coordinate argument nodes at each authority level
2–4 and none at levels0–1. An audit traverses the real
`StockCommandTree.player` wire tree, not a manually inflated feature inventory.

The missing projected branch was `loot give <players> mine <pos>`
(native nodes 1765/1852/1853/1864/1865). Its existing owner was already
implemented but the coordinate completion router had excluded loot.
It now uses the pinned native parser cursor at that exact projected path,
including already supported execute redirects. The duplicate direct execute
fallback is removed: an actual native-but-unprojected modifier such as
`positioned over` can no longer be claimed by the generic positioned prefix.
No new loot target, executor, selector, operator permission or inventory
capability is installed. Existing directly executable setblock/fill/clone
routes remain unchanged even though the ordinary wire tree does not advertise
them in this slice.

StockProjectedCoordinateCoverageTest checks every one of the 16 actual
coordinate nodes, direct and nested, all three authorized operator levels,
three syntax classes (empty, relative and local): 288 exact suggestions
packet range/body responses, plus loot mine-specific invalid/complete,
UTF-16 selector, removed-fallback and nonprojected/permission controls.
The coordinate-source fixture also checks ColumnPos/Vec2 local, float and
mixed-prefix handling without claiming 2D command projection.

StockLootCoordinateOwnerTest applies the actual response range to direct
relative, positioned nested and local eye-anchored loot mine; the existing
physical saved owner reads distinct stone/dirt/granite blocks and existing
inventory command owner inserts the three corresponding items. Level1
requests and execution are refused, and the target/control blocks are
unchanged after cold Anvil reopen. No new terrain writes from loot, no
custom recipe or extra authority.

This closes coordinate-source behavior for the *currently projected ordinary
stock tree*, not every native command or arbitrary custom/plugin tree.
Nonprojected facing/heightmap/loaded/biome/2D and other loot branches remain
outside the current command owner. Source-derived packet and physical
fixtures, not a claim of complete native executable or official-client parity.
