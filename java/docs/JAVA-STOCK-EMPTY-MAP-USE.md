# Actual stock empty map use (CAL-167)

The existing authenticated Play use-item ingress dispatches the ordinary
one-count empty map to its current held-hand instant item owner. Admission
requires the real bound player entity, loaded and alive authoritative
movement, an ordinary component-free map, no cooldown or external menu,
and Survival/Adventure. Creative, stacked maps, custom after-use
components and full-inventory overflow are not admitted. No arbitrary
position, named target or new creative capability is accepted.

Native floors the player's current feet and makes a fresh scale-zero
map centered on the 128-block grid. The real SavedWorldStart shared
map family reserves a new world-wide ID and durably publishes the
index and blank nonlocked, player-tracking map in the actual stock
dimension. Only then does the existing used-item statistic advance
and the sound get emitted, while the held empty map is still present.
Native registered ui.cartography_table.take_result uses source PLAYERS
and the player's entity, with its actual level's independent sound
seed sequence. The actor uses the current packet sink; other nearby
same-level players use the ordinary level sound audience. The actual
held slot is replaced, and the inventory menu repair advances its
revision and forces the remote mirror as native send_inventory does.
The existing player swing/attack-strength reset owner sends the
ordinary predicted swing to its peers, not to the actor.

The new saved map retains a genuinely blank raster on creation. A
subsequent automatic inventory tick in hand would require native
terrain sampling. The current delivery owner correctly refuses that
draw (and future passive stale-raster publication) rather than lying
with blank map data. Live drawing, frame tracking of this unlocked
map, multi-stack/creative allocation and overflow remain unsupported.

StockEmptyMapUseOwnerTest drives actual PlayItemUseIngress,
LiveBlockUseIngress, real player inventory/stat, physical map index
and save files, independent level sound sequences and LivePlayerPunch.
It exercises main hand, offhand, Adventure and Survival, two dimensions,
negative floor boundaries, two consecutive sound seeds in the same
level and reset of the End sound stream. Full-count/creative requests
do not allocate or award; the fresh ID is durable before the ordinary
held-hand mutation and a second filled-map use does not repeat it.
The cold map index reads 9 from initial 6; all three saved map data
records have correct native dimensions and scale. The actual carrier
refuses an unproved subsequent draw.

The isolated stock_empty_map_use_fixture.calx calls actual native
next_map_id/Drawn, Maps.set, MapData.fresh, filled_map, PlayerStats,
ItemStack.sent and real native packet writers for sound, inventory and
swing. All 12 ordered output rows (672 bytes) match Java byte-for-byte,
SHA-256 5263fb023225c349edd143bd38619eec85038b19d8b92e90e78d45a8a775b94c.
The fixture proves the native data and packet subset, not an official
Minecraft client or a complete mutable map drawing implementation.
