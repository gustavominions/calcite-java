# Locked ordinary map holder decorations

The existing world-wide map carrier is extended to ordinary locked stock maps
with tracking enabled in the Overworld or End, no saved banners/frames/guest
marks and no named decorations. Its recipient set is unchanged: only
connections with the same actual, admitted map in their direct stock inventory/
equipment. No client map request, ID lookup by an untrusted caller, guest
operation, or level broadcast is introduced. The position and yaw come from
each holder's actual authoritative movement snapshot and the name from its
authenticated profile. Equipment visibility uses the current pinned negotiated
item tag minecraft:map_invisibility_equipment (the exact local verified
protocol-779 registry fixture contains one item); an unavailable visibility or
position receipt refuses the tracked subset.

Each tracked map has an owner-local ordered player decoration table. Native
reference arithmetic uses scaled single-precision coordinates, signed half
pixels with the -128/127 edges, PLAYER (0), PLAYER_OFF_MAP (6),
PLAYER_OFF_LIMITS (7) or no marker, and signed yaw adjustment before rounding.
A different dimension does not replace an existing marker; a departed holder
removes it with the native removal-and-advance order. The source's hidden
ticking-vs-other-holder rule and removal dirtying even if the marker was absent
are preserved. Both the first complete raster and later decoration-only
updates follow the source's per-holder dirty counter (only the first and then
every fifth dirty query). Successful recipient publication alone acknowledges
the packet. The raster and saved physical map are unchanged.

The previous static delivery path remains supported. Its empty decorations
also become dirty when a native ordered removal would do so. Nether tracking
still needs the exact ticking level game-time source for the rotating marker,
so is refused; unlocked map drawing, persisted banners/frame updates, guest
marks, item named marker handling, nonstock registry projections and full
#1791/#1793 parity are not implemented here. The production caller participates
in the existing Java inventory/Play turn; the exact entire native PLAY phase
order is not claimed.

The independent Calx fixture java/tools/reference/stock_locked_map_decoration_fixture.calx
executes the actual MapData.tick_carried_by, update_for and protocol writer at
0a957126 over the moving map holders (near/far, edge, negative yaw, dimension,
hidden, drop/rejoin/disconnect, unlimited range). Across 54 observations there
are 5 initial full rasters, 7 decoration-only packets and 42 silent outcomes.
All 12 original packet bodies and all silent outcomes match the Java owner's
native-table output exactly, TSV SHA-256
`6070359270b3dbc1a3baadd9cf4da6bdb95d40035ac2c6cd5c85f8997b1ce4e3`.
Copy the fixture to src/rig/port_locked_map_decoration.calx in the matching
native tree and compare stdout against
calcite.runtime.StockLockedMapDecorationOwnerTest --native-table.

The Java focused test reads the physical saved-map owner and actual stock
inventory holders, refuses a nonholder, observes holder identity and real
source bytes through the fixture, and refuses tracked update without an
authoritative pose. With CALCITE_TEST_REGISTRY_SNAPSHOT bound, it also verifies
the exact negotiated visibility tag. The production PreparedWorldPlay caller
compiles against that tag and authoritative pose; no official client or full
socket transport acceptance claim. No server-wide speed claim.
