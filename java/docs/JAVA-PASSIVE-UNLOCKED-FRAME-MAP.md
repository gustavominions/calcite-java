# Fixed map frame: unlocked saved raster with proven no drawing

Native `framed_map` calls `MapData.tick_carried_by` and
`update_for`, not `MapData.update`. An ordinary player's unlocked
map drawing, however, can mutate that same map. The passive stock
fixed-frame owner therefore admits an unlocked **nontracking** stock
saved map only while the actual hand owners cannot enter an
unproved draw. All previous MAP_ID-only physical fixed frame,
saved decoration and frame/guest-marker fences remain.

Before the actual fixed-frame admission or a due frame callback
publishes its map, the owner checks the currently admitted players'
selected slot/offhand and separate saved MAINHAND row. Different
stock MapItem variants with the same numeric map ID share this
raster hazard. A selected/offhand map is safe only with a known
authoritative pose and a different map dimension, or a same-dimension
draw window outside every possible native drawing read (including
the shading row). That exact window is the existing source-proved
inventory drawing fence. No unsafe hand or unknown pose can get a
map packet from this path. Once a potential draw is observed the
shared map is refused for its entire live owner lifetime, before
any more frame or inventory packets, even after returning to a
clipped/passive state. No actual drawing is implemented.

The existing carrier list and recipient sinks are unchanged. The
actual stock player Entry additionally registers an observation-only
hand guard, so even an in-play player before the first ordinary map
carrier tick cannot be mistaken for a complete safe drawing cut.
It is not a carrier, subscriber or recipient, and closes with the
ordinary player owner. Actual registered carrier turns still apply
their existing unported-draw refusal on inventory ticks. Locked
maps retain their previous path without these unlocked checks.

`StockPassiveUnlockedFrameOwnerTest` reads physical saved player/map
and frame files: a canonical woodland variant in a held fixed frame,
a near player with the exact variant in a passive inventory slot,
a far same-level selected classic item with the same ID and a player
in another dimension with the woodland variant in offhand. Actual
frame pairing and the existing six due tracker turns send exact
native packets only to their existing same-level frame recipients.
Pending observed actual selected/offhand holders for separate maps
with unknown/in-range pose cause refusal without any carrier or
recipient. Moving the selected classic item into range before its
own next ordinary inventory tick fences that shared map at the next
actual frame callback. Moving away, later inventory/frame ticks and
physical frame reactivation cannot restore stale raster publication.
Actual sidecars and map files remain byte-identical.

Use `build-passive-unlocked-frame-fixture.py CALX-SOURCE output.calx`
to combine the existing generated native BlockLevel/BlockAccess
trap and stock facts with `stock_passive_unlocked_frame_fixture.calx`.
The native `MapData.update` is called unchanged for all sixteen
phases with and without a ceiling at the actual clipped hand and
different-dimension offhand; it requests no chunks and changes no
pixels. The in-range selected hand requests a chunk in the native
always-unloaded trap, proving the later transition is not in the
no-drawing subset. The native fixture uses actual
`Hanging.load_onto`/Tracker packet writers and
`MapData.tick_carried_by`/`update_for` for the safe turns.
Compare with Java `--native-table`: 20 lines, 164,433 bytes, SHA-256
`a6caf5fe6d28408b8b9b7094f4f23c15b988f7fd15320c553a1272f17c221343`.
The native fixture does not pretend to reproduce a loaded-terrain
draw; subsequent Java refusal is a deliberate unsupported-path
fence. No frame mutation, drawing, recipient widening, permission
change or full source/playability parity is claimed.
