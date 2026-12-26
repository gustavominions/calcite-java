# Stock empty map use: fitting stacks and authorized creative

Extends the first one-count map-use slice through native
Inventory.add's existing actual Java GivePlan. The current held
ordinary map and authoritative stock creative gamemode are checked
through the same existing inventory owner; normal creative packet
admission is unchanged. No target coordinates or custom components
are accepted.

For a noncreative source count above one (up to the ordinary max
64), preflight requires a physical inventory free slot before
allocating a fresh saved map ID. Native selected/offhand/other
matching-stack merge, then first-empty order is already implemented
by GivePlan. The new plan commit verifies its unchanged selected
slot, physical inventory, offhand, exact source and no insertion
overlap with the still-present empty map, then shrinks that source
before committing the actual insertion. Native inventory content
resends with the normal new menu revision.

Authorized creative retains its exact source in hand and allocates
the ordinary saved map using the same index/data owner. Native
Inventory.add in infinite materials means that a result with nowhere
to go is discarded rather than dropped. The actual GivePlan commits
only the fitting insertion: a full creative inventory without a
matching destination remains unchanged and no phantom packet/item
is made. Native still awards the used stat and sends the ordinary
level sound and peer-only swing after allocating the map. No
immediate full inventory packet is sent in creative; the same
ordinary remote mirror sends a real changed slot in the actual
broadcast pass, or no delta where the new map was discarded.

A full survival inventory with no guaranteed free destination is
conservatively refused before allocation, including future-ID merge
cases where destination can't be known until allocation. Native's
physical drop uses the exact player LegacyRandom float motion and
server-only swing, which the current general remainder toss doesn't
prove. No fake drop or count reduction is attempted. Custom
after-use components, creative without the authoritative mode,
and live map raster drawing remain refused/unimplemented.

The actual StockEmptyMapInsertionOwnerTest uses real saved
inventories, real level sound sequence, ordinary Play use-item
dispatch, actual GivePlan, LivePlayerPunch and physical map
index/data. It covers survival count2 first empty, Adventure
offhand count3 selected future-ID matching stack merge to 64,
Creative first-empty ordinary slot delta, Creative full discard
(stat/sound/swing + durable map ID but no item/delta), and Creative
offhand selected merge. It verifies no unsupported survival
allocation/consumption. The cold index advances from 6 to 11.

The isolated stock_empty_map_insertion_fixture.calx calls native
Inventory.add, Menu.sent_all/sync_slot, next_map_id/Drawn,
MapData.fresh, PlayerStats and the native packet writers. Native
and Java 20 ordered observations are identical (844 bytes),
SHA-256 eccf4865f569259f439e2af72fef3096546b5e4688bad5606da0bd7978e05138.
The preceding one-count owner test retains its native receipt
and now checks the full survival and unauthorized creative refusal.
