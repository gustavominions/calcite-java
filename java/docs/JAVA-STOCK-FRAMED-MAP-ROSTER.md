# native framed-map settled roster in the existing physical owner (#1791)

The source update `2c0d98be` (#1791) takes one native `Carriers`
snapshot for all current framed-map recipients, and lets each
`MapData.tick_carried_by(... frame, settled)` skip a holder-list
pass only after the preceding recipient established that all
current holdings have a live, nonhidden roster entry. A removal
advances past the next holding as in the native ordered list; the
frame marker, inventory item+map ID comparison, own absence
removal, hidden-player removal, packet dirtiness and every-fifth
dirty decoration cadence are unchanged.

The stock actual fixed-frame recipient owner uses its current
registered in-play carrier lives and the same per-due snapshot.
This implementation now indexes the holding lookup by actual
Carrier *identity*, not by name, slot, map ID or a reused entity
number. The separate ordered list is still authoritative for
native iteration and deliberate skip-next removal. When a life
is retired, both the actual list entry and identity lookup are
removed together. A new actual life starts a new holding even
where its plain player name is identical.

Native `setDecorationsDirty` dirties every existing holder,
including when an absence removal removed no icon. A map-wide
generation represents exactly this predicate without writing each
holding on each recipient turn. New holdings have never
acknowledged a generation; only a successful decoration update
acknowledges the current generation. Silent dirty turns advance
the same holder cadence, an unsuccessful packet send advances
neither its dirty cadence nor its acknowledgement, pixel patches
remain independently dirty, and the wrap fence explicitly
invalidates every live acknowledgement. No new visibility
audience or authority is added. The identity index and lazy
generation remove the repeated linear holding lookup and usual
per-recipient dirty fanout, without a whole-server TPS claim.

## actual native executable and physical owner witness

`reproduce-framed-map-roster.sh` verifies the current pinned
`src/world/maps.calx` SHA-256
`90b9d9dbd6a1633e4a9e0931495187acb433e0e9f15bc0a03f33fb54ef6ab0a6`
and extracts the real native Carrier/Carriers/Seen/Holding/MapData
types and exact `tick_carried_by`, `holding`, `update_for`,
`add_named`, decoration arithmetic and dirty methods. It compiles
these actual source methods into a small isolated native fixture
with pinned Calx compiler `34c6db6258fa`, without the native
network/server build. Its stack has only the ordinary item and
map_id and its markers have no names; the unrelated named/text
paths deliberately trap. The fixture initializes the exact saved
frame marker as native reads it, and writes `MapSent` using the
source-format unnamed protocol 779 fields (packet ID from
`protocol/ids.calx`).

A short native map using the actual settled flag and a long
native map forced to revisit the full holding list compare every
outbound packet/silence in the same deterministic roster replay.
The native source assertion requires over 1,000 skipped passes;
it passes. The Java `StockFramedMapRosterTest --witness` then
runs the same sequence through the actual canonical physical
fixed-frame entity sidecar, shared world map and registered
ordinary packet sinks. It compares the complete native output
byte-for-byte, and the normal regression also asserts the native
ordered TSV digest.

**32 actual registered lives, 80 due frame turns, 1,851
ordered observations (including silence), 384 actual packets,
640,083 packet bytes and 38 full rasters**. TSV size 1,308,500
bytes, SHA-256
`05523c9d33e9452a6703372172f1776794118bcdb7bc45ebf28fcaa8d547b58e`.
Eight ordinary inventory marker seeds, 13 actual replacement
lives, 145 hidden recipient turns, 495 inactive and 222
other-realm silent turns, 958 wrong item or map-ID observations.
Exact named *player life* rather than same-name alias semantics,
native hidden-other removal and the native own-current tick
behavior, inventory compatibility, full and later decoration
packets and their silence/cadence are all included. The retired
physical source is ticked again and sends nothing. The saved
map and physical frame sidecar stay unchanged until the actual
map-only checkpoint, which is recovered byte-for-byte with the
same authoritative saved frame and raster. No new cross-level
recipient or departed-life publication is introduced.

The witness covers this complete admitted live-roster settled
and dirty-update feature, not every surrounding #1791 code path.
The native dead/not-in-play level-slot fallback, unsupported
nonfixed frame interaction/destruction and unframing, arbitrary
guest/plugin markers/registry sources, unrestricted native
read-now drawing continuation and the full region-lent map
provider/merge lifecycle remain outside this proof. It is not
complete server playability, #1793 hanging lifecycle or a
throughput benchmark.
