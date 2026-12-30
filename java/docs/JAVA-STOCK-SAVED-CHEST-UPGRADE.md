# Existing stock same-center chest UpgradeData fixer

This extends the already-proved ordinary dry UpgradeData holder in
`JAVA-STOCK-SAVED-DRY-UPGRADE.md`. It takes the native `CHEST` fixer in
`world/upgrade_data.calx` and its actual Level `swap_chest_items` owner.
The native order is significant: for two same-kind dry single chests
with the same facing and a neighbor across it, set the other half
first, swap the two `Items` tags only for north/east, then set the
marked chest half. A duplicate later index sees the already-linked
state and does not join or swap again.

This is a player-free, same-center ordinary/trapped chest route. Both
saved rows must already be present exactly once, have the native
stock identity at their held state, and contain only canonical scalar
stock Items with unique ordered slots (and an exact empty components
tag if present). Existing loaded item validation is shared without
relaxing the separate clone/retirement API. Pending loot, custom or
opaque components, locks, names, packed/unknown rows, wet chests, an
ineligible row, a cross-column pairing or a current registered player
(including spectator), private managed/provider or replay owner refuse
this route. No container or menu admission, item generation, drops,
neighbor ticks or arbitrary block-entity creation is added. Other
columns still have the original dry, no-block-entity source gate.

The same exact physical 3×3 read proof precedes the entire operation.
The plan retains source row order and the exact native `Items` tag
bytes, records the other-half-before-center transition, and clears the
marker with both state changes and both existing inventory rows in
one physical center receipt. Native chest public projections contain
no Items: the existing packet projection is checked unchanged before
any write and before its durable publication. No private inventory
packet is created. The existing light owner and flags 18 publication
are preserved, no new neighboring write authority.

`java/tools/native_saved_chest_upgrade.calx` runs the unmodified native
`world.upgrade_data.upgrade_chunk` on a real Level with all official
26.4.1 block/biome/fluid facts and official native ItemCodecs. Sixteen
stock pairs cover both chest kinds, all four facings and both across
directions, with 48 ordered/duplicate marks and distinct saved scalar
items. Native full before/after voxel cuts contain 1,769,472 words;
32 states change, 16 of 32 Items rows swap, and every neighboring
voxel is unchanged. All 64 actual native saved NBT row bodies are
captured (before/after), and compared in Java with exact named NBT
bytes and physical absolute coordinates. Compiler Calx ff3db0faa923,
executable SHA-256 `310ba01f18f4dd9092e26ff827bc372b4a5d10682a46e3081c5b5549658df47c`.
Native raw 7,088,744 bytes, SHA-256
`615df80a2c3bf9bae8cce77c36a69080f500557547b99c970571e0db5a117d31`.

`calcite.runtime.SavedChestUpgradeTest <native-binary>` loads the same
actual nine physical FULL body sources across four region files, lit
in advance through the existing detached ordinary light owner. It
checks all native state and row results on the actual block-ready
holder, the exact durable center and independent cold receipt, 32
accepted flags 18 block updates in native pair order, unchanged
private client projection, the real registered-spectator gate, and 32
unchanged raw physical neighbor comparisons. Direct missing/duplicate
row, unresolved loot, unsupported player ownership and cross-column
pair controls refuse the whole plan. The original dry-only test stays
separate; no native drops/neighbor-tick execution or official client
playability is claimed.
