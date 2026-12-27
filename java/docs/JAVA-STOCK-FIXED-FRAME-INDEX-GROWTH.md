# Missing physical frame anchors on locked tracking maps

Calx `src/world/maps.calx`, `MapData.tick_carried_by`, removes a
previous decoration only if the physical anchor already had a saved
record with a different entity ID. It then puts the live decoration
and puts the position record in the durable frame index. An inserted
position is dirty, even when its entity key already existed as a live
decoration. Live decorations preserve insertion order; saved frame
positions pack in JavaHashMap bucket/chain order.

The production fixed-frame owner now admits a previously absent position
on a canonical, current-version locked Overworld tracking map with one
to six existing ordinary frame records and no banner or guest markers.
The existing sidecar, fixed-row and ordinary item gates remain in force.
The shared map owner reserves distinct unsaved positions up to seven
total anchors, including frames parsed earlier in the same column and
pending frames owned by other columns. Failed activation, unloading or
level shutdown releases the tentative reservation; ordinary unloading
does not destroy a saved marker. Admission does not mutate the map.
Only an actual still-managed view's due turn with an existing same-level
recipient can insert. Stack-only callbacks, arbitrary positions and the
old replace-only store transaction do not gain insertion permission.
The map-only save and rescue journal keep their existing before-image
checks. No first anchor on an empty index, eight-row map, mutable raster,
frame destruction or general server parity is claimed.

The extended `StockTrackingMultipleFixedFramesTest` exercises two actual
owners and two physical entity columns, six saved rows, colliding entity
IDs and six positions in one hash bucket. It checks candidate capacity,
zero-recipient silence, unloading/closing a pending owner, a stale
holder turn, exact full packet bytes for two same-level recipients and
no cross-level packet, native-source-derived marker values and both live
and durable orders. It checks unchanged entity sidecars, exact map image
after cold rescue and refusal of an eighth anchor. The existing 44-row
native fixture remains a regression for replacement. The added insertion
expectations are derived from source, not a newly captured native run.
