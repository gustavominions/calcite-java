# canonical pending-loot crafter failure (CAL-335)

Native `src/world/block_updates.calx` crafter_craft and has_loot_table:
the pending LootTable path returns CRAFTER_FAIL before recipe or loot loading.
`src/world/analog_output.calx` CrafterBlock's getRedstoneSignal deliberately
does not read pending loot, and counts the disabled slots. The preceding
canonical empty owner now also admits an existing valid minecraft resource
string, optional LongTag LootTableSeed and genuinely absent/empty Items.
All other canonical row/identity checks remain unchanged. It neither
looks up a table nor uses its seed, and no recipe/inventory API is exposed.

Native flags2 triggered row and 4-tick failure owner, countdown and existing
comparator path are reused. The table, absent defaults and explicit seed
(including 0 and negative/large values) are left unchanged through physical
Anvil saves, trigger/fall and cold queued failure. Direct, rigid-conductor
and zero-input comparators retain exact disabled slot signal; an empty signal
does not generate loot. Malformed table/seed, nonempty pending row and
unadmitted namespace remain unsupported.

StockPendingLootCrafterTest: 6,144 canonical orientation/slot/default-table
combinations, 12 actual physical table+seed rows, 36 flags2 publications,
24 native-format event1050 bodies through cold 4-tick queue, direct3 /
conductor9 / zero real comparator controls and four refusals. The supplied
dimension random throws on any draw, physical NBT compare retains exact
table/seed/unused fields, no item or loot results. Source-derived physical
test, not latest native executable comparison or total source revision
completion.
