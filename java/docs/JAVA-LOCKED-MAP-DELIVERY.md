# Ordinary locked map first delivery

The existing ticketed stock PreparedWorldPlay owner now calls the world's map
carrier from its active, living player inventory turn. No map-request packet,
arbitrary map-ID input, command, external service or guest API was added. Only
map IDs in the existing admitted stock player's direct 36 inventory or ordinary
equipment slots are considered, and these go through the existing saved-map
owner. The update is sent through that player's ordinary own connection, not
broadcast to level peers.

Supported here are immutable stock maps with locked=true, trackingPosition=false,
no persisted banners/frames/guest marks and no named map decorations. They have
one full initial raster with an explicit empty decoration list, and no dirty
patch thereafter. An unsupported named decoration disables this subset for that
map, rather than sending an approximate or clearing packet. Unlocked/tracking,
missing/unreadable data, extra worn mainhand map rows and opaque marks do not
enter the subset. Worldgen/map drawing and mutable banner/frame/guest decoration
publication are not implemented by this change.

The per-map holder list tracks separate connection lives; it follows the
source's ordered remove-and-advance rule on each carried tick (including repeated
stack ticks). A player who drops and retrieves a map while nobody else checks it
doesn't receive an unnecessary full update; where another holder observed them
gone, the next holding is fresh. The connection life is retired on respawn and
close, but not by ordinary realm movement. A failed send isn't acknowledged,
and the holder's immutable encoded raster packet can be shared by ordinary
transport framing. No packet is emitted merely because the map file exists.
A map's first legitimate read uses the existing world cache, and a failed read
doesn't repeatedly access the same malformed saved file. No saved data is
rewritten.

At native 0a957126, java/tools/reference/stock_locked_map_delivery_fixture.calx
runs the actual MapData.tick_carried_by, update_for and ClientboundMapItemData
packet writer for first holding, two simultaneous holders, quiet repeated
updates, drop/reacquire, drop observed by peer, disconnected life and a new
life with duplicate stacks. The 8 output rows comprise four original
16,397-byte protocol 779 map bodies plus four silent outcomes, byte-identical
to the Java test (131,188-byte TSV with hex, SHA-256
`62923bea4260b417bddf0b1be5c823f98364844a1b147bdc341e5917a81a6301`).
Copy the fixture into src/rig/port_locked_map_delivery.calx of the matching Calx
tree; compare stdout with calcite.runtime.StockLockedMapDeliveryTest
--native-table.

The Java focused regression uses a physical temporary saved world and actual
StockPlayInventoryOwner carriers bound to its real cached map source. It asserts
per-life independent receipts, failed send retry, malformed/absent/unsupported
data suppression, duplicate stacks, offhand, named-decoration refusal and
unchanged original map file. The production PreparedWorldPlay call site is
compiled; no official Minecraft-client or end-to-end transport acceptance,
full #1791/#1793 parity or whole-world speed claim.


## Stock exploration map targets

Calx 0a957126's ordinary `exploration_map` loot function writes the
`minecraft:map_decorations` key "+" with a stock type, coordinates and
rotation. The old Java live inventory codec did not admit this component.
The ordinary saved/player slot codec now admits **only** a filled map
with that one typed, bounded key, reusing the existing stock component
format. Other keys, component removal, multi-key, custom and non-map
rows are still refused. The BASIC creative ingress codec is unchanged.

The actual stock carrier uses a target only when its exact map ID and
typed mark were in this player's server-loaded initial saved direct
inventory/equipment. A manufactured or changed post-join stack cannot
introduce marker coordinates. The holder still must currently carry the
map normally. No lookup by arbitrary target coordinates, no map request,
chunk access or recipient expansion is added. This provenance cut means
server-generated/transferred new target stacks without an initial saved
receipt still refuse this feature.

After the existing player marker phase, native `MapData.add_named`
adds "+" only if it isn't already shown. The ordinary locked/passive
unlocked Java map owner now does the same: a later stack with another
target (or none) does not erase the first shown target. An out-of-range
limited target that never entered the map does not reserve its key.
Nether rotation uses the ticking carrier's real game time, including
non-tracking maps. The marker remains runtime-only as in the native
named decoration path; source map files stay unchanged.

The physical test `StockExplorerMapTargetOwnerTest` saves/reloads player
inventory through `PlayerSaveFiles` and its stock storage codec, opens
actual world map files, and exercises ordinary/current holders, a second
holder, first-key wins vs clipped targets, bare copies, tracking and
Nether time. Invalid or changed post-join targets and nonholders cannot
publish data. The original map files are byte-identical after close.

Native `stock_explorer_map_target_fixture.calx` calls the unchanged
`MapData.tick_carried_by`, `update_for` and protocol 779 packet writer.
All 112 native packet/silent outcomes matched the Java observation
table byte for byte (SHA-256
`c2722cbcd7e24c91be4465ba329e9ebb23deaba6e26b4a60fc81ee08885b45fb`).
The fixture is placed in the matching Calx tree as
`src/rig/port_explorer_map_target.calx`; compare stdout to
`StockExplorerMapTargetOwnerTest --native-table`.
No full exploration-loot generation, unlocked terrain drawing, live
frame admission, guest marker API or full #1791/#1793 is claimed.


### Transfer from a loaded physical dropped item

The same existing provenance boundary now also accepts the exact target
tuple read from a valid loaded loose item in a physical entity Anvil row.
The real `PreparedWorldPlay.collectItems` calls its existing insertion
owner with the collecting player's stock inventory. Only after that
owner has actually inserted a positive amount does it deliver the
loaded-item receipt to this same collecting player's map provenance set.
A partial pickup grants only that exact tuple and retains its physical
remainder; it still emits no full pickup notification. Failed insertion,
an unreadable item, or a freshly created runtime dropped item grants
nothing. The receipt has no serialization or client input channel.
No matching physical holder means no new map recipient. The conservative
refusals for unproven coordinates, runtime-only targets, earlier refused
maps, same-level drawing, and live frames remain intact.

`StockExplorerMapPickupOwnerTest` activates three physical item sidecars
and uses the real collect-and-broadcast path. Full collection removes
the loaded row; partial collection inserts one of two items into the
collecting stack and leaves exactly one in the sidecar on cold readback.
The complete/partial insertion flags and the two full native map
packets (65,625-byte observation file) are byte-identical against
`stock_explorer_map_pickup_fixture.calx`, which calls actual
`ItemEntity.loaded`, `menu.pick_up`, `MapData.tick_carried_by`,
`update_for` and the native packet writer. SHA-256:
`acb359eeabc791e2d70b8baad59ec341b2853a1c41a04dc7f6977ee74da26459`.
For the fixture, put it in matching source as
`src/rig/port_explorer_map_pickup.calx`.
The failed insertion and newly created runtime drop controls do not
issue a target receipt or publish map data. All source map files are
unchanged; ordinary item pickup/tracker and existing map tests pass.
This is not full player-to-player live toss provenance or cartography
result processing; a later physical saved-item load is the bounded
source of this new receipt.
