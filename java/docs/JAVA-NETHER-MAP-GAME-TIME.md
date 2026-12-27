# Nether map rotation from the actual world clock

The ordinary locked stock map carrier now supports player tracking on maps of
minecraft:the_nether under the same no-banner/frame/named/guest decoration
restrictions. The marker's time is the authoritative ticking carrier's level
game_time, not the day clock, wall clock, player's age, or the time of the
other marker holder. The actual world Tick owner exposes an OptionalLong
receipt from its loaded Timeline/simulation. A detached or unbound owner
supplies no receipt; thus arbitrary negative signed time values (including -1)
are not confused with an unavailable clock. The current PreparedWorldPlay
authoritative pose carries this receipt. Missing time refuses the tracked
Nether map subset. The existing admitted inventory/recipient and negotiated
map invisibility rules are unchanged.

For Nether player markers the signed time divided by ten is narrowed to an
int, then its source wrapping product and sum, arithmetic shift, and low four
bits give the rotation. Other dimension markers still use yaw. A ticking
player in another dimension can update another holder's Nether marker with
the ticking level's game time. This does not add map drawing, non-stock
dimension behavior, guest markers, frame tracking or saved map writes.

The actual temporary saved-world MultiDimension clock test loads LevelData
Time=12345 (distinct from the day clock), runs normal ticks and two paused
ticks without generating chunks, and passes the real optional time receipts
to the existing stock inventory/map owner. A separate two-holder sequence
has distinct current and other-holder clock values and mixed dimensions/
hidden state; then seventeen near-boundary, negative and signed overflow
time values verify exact native wrapping behavior. All original map images
remain byte-identical. Missing authoritative time emits no map packet.

The independent Calx fixture java/tools/reference/stock_nether_map_time_fixture.calx
runs actual MapData.tick_carried_by, update_for and ClientboundMapItemData
writers at 0a957126. Across 59 observations: 20 complete rasters, five
decoration-only deltas and 34 silent outcomes, all exact. TSV SHA-256
`58f5b0ad3633671c520e3190833d3d74f1a8c12b86d2e1d8e53b68e1ee496d7b`.
Copy it to src/rig/port_nether_map_time.calx in the matching native tree
and compare stdout to
calcite.runtime.StockNetherMapTimeOwnerTest --native-table.
The earlier Overworld/End and static map carrier fixtures remain exact.
No end-to-end official-client or full #1791/#1793 parity or speed claim.

## Actual ordinary factory and encrypted map recipient

The existing prepared player's map pose already requests
`TicketedWorld.authoritativeGameTime()`, and MultiDimension owns
the exact signed saved game time. The ordinary OnlineWorldFactory
decorator previously inherited the absent default, so the proven
Nether map marker route refused ordinary network holders despite the
actual owner knowing the time. The exclusive vanilla nonrecording
factory now forwards that existing read-only receipt. It does not
use the wall clock, infer a realm, create a map or admit another
recipient; all existing saved-map, holder and source gates remain.
The recorded factory still returns absent.

`OnlineAuthoritativeMapClockTest` compares the actual stock factory's
physical saved game time -1 (not an absence sentinel), a frozen turn
that remains -1 and one normal turn that reaches zero. Its real
recording factory continues returning no authoritative map-time
receipt. The historical actual wrapper fails the signed ordinary
receipt with an empty optional.

`StockNetherMapClockTcpTest` covers actual synthetic encrypted
loopback profiles in the regular stock factory. A saved held locked
Nether map is delivered with its exact 16,384 raster bytes and
native marker position/rotation at frozen saved game time 12345.
Twenty normal game turns reach 12365, followed by the expected
marker-only update (rotation 0→6 with no raster patch). A nearby
Playing peer not holding the map receives no map updates. Two
healthy drained saves and a cold physical world read retain game
time 12365 and byte-identical locked map contents. This is the real
ordinary held-map route, not an official Mojang-client claim or new
map drawing/recipient/recording admission.
