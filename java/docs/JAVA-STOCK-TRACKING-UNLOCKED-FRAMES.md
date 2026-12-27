# Tracking fixed frames without a possible inventory draw

Native `ServerEntity.sendChanges`' `framed_map` calls
`MapData.tick_carried_by` and `update_for`; it does not run the terrain
drawing pass `MapData.update`. Locking the map is not a requirement for
the native frame marker index. An unlocked map can still receive a
frame-only update where the existing real inventory owner proves its
draw path cannot read any drawing cell.

The physical tracking fixed-frame owner now allows an unlocked,
canonical current-version map with the same bounded frame-source shape.
It retains the existing proof used for nontracking unlocked frames:
all active real inventory draw guards and registered carriers must
have no hand that can possibly draw this map ID. A clipped raster
window or a known other level is safe. Missing/invalid authoritative
pose, an ordinary selected/offhand map whose drawing window can reach
the raster, or a distinct unresolved MAINHAND row makes the shared
map owner refuse the map for the rest of its lifetime. This proof is
checked both when the physical row is admitted and on every actual
due receipt, including insertion of a previously absent anchor.
The refusal removes live map publication state even if the player
has not had their next ordinary inventory turn yet. Previously valid
physical frame updates can complete their existing map-only CAS and
rescue checkpoint; the lock flag and pixels never change here.
No terrain sampling, mutable raster, cross-realm marker admission,
guest markers, frame destruction or recipient expansion is included.

`StockTrackingUnlockedFixedFrameTest` uses two real packet sinks, a
third receiver in another realm and five physical frames with actual
stored maps. An existing anchor and a missing one update with clipped
or other-level draw guards, giving four exact source-derived packet
bodies (including all 16,384 raster bytes). A tentative insertion
loses its authoritative pose before the due receipt and is refused;
the ordinary near offhand and unresolved separate MAINHAND controls
are refused before frame admission. A receiver later selects a map
within drawing range, while another guard enters the map's dimension;
both maps cease publication on the next actual frame due turn and
stay refused after movement, equipment changes and column reload.
Exact physical files, cold journal rescue, lock flags and raster
bytes are verified; untouched sidecars and refused maps remain exact.
This is a source-derived physical parity slice, not a new full Calx
server packet capture.
