# Actual passive fixed-map frame and map owner integration

StockFixedMapFrameEndToEndTest exercises both implementation slices
together. A physical Anvil sidecar contains a valid stock fixed filled
map, another with tracking, another unlocked, and a nonordinary named
one. The actual frame resident owner uses the production map-admission
and due callback against the same exclusive SavedWorldStart map owner.
Only the correctly admitted physical map gets a runtime ID and a
paired normal entity metadata stack with count 1 and exact saved ID.

Two real ordinary player inventory/carrier lives from saved player
files are in the frame level, one nearby and one (800,800) outside
frame entity tracking radius. A third is in the End. None carries a
map. Actual initial frame run0 emits the full native 16,397-byte map
body to both same-level peers (SHA-256
47196fe9cd62e5b63382b381931151091bd49ab4683a34951f54fcc1c8d24ca1).
The sixth due run50 emits native dirty-decoration-only body
35070101010000, SHA-256
6539fc7294074c47a02ef48bcccf9abce46806529973dd685553eec477e31203.
These are exact native bodies measured in the companion
stock_fixed_map_frame_delivery_fixture.calx, not Java-generated
expected packet layouts.

A stale resident cut, unlisted/idle turns, and physical withdrawal
do not produce delivery; the other-level peer receives no frame
packet. The original saved entity and map files remain unchanged.
The test is a physical owner-to-packet-sink integration rather than
an official Minecraft client or TCP session test. It covers only
the admitted immutable locked nontracking map subset.
