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


## Empty source and larger bounded indexes

The physical owner now admits the first anchor on an exactly canonical
locked tracking map with no saved frame list. The bound is the existing
256 saved-marker row limit. Native runtime `calx_jtable.c` at pinned
compiler `d41d6e119a66983359184bdde464281da7c4debb` uses a default
16-bin table, a three-quarter load threshold, stable chain splits and
treeification on appending beyond eight entries (or forced growth
below 64 bins). With at most eight entries per proof bin, persisted
order can safely reconstruct the native current table. Below 13 rows
the proof uses the low four hash bits; below 25 the low five bits;
otherwise the low six. Thus no tree or collision-driven excess growth
is possible. Every tentative registration is checked against the
current proof bins, not a future capacity, so receipt order cannot
break the proof. Ambiguous collision shapes, tree bins, more than 256
rows and unsupported map contents remain out.

The physical regression starts from a current-version map without a
frame list, activates thirteen actual fixed frames and passes through
a real 16→32 index transition. With no recipients the saved index
stays absent; on due turns the actual existing same-level sink receives
the map, while another dimension receives none. The exact checkpoint
is restored by cold rescue and the entity sidecar is unchanged. The
pending reservation case also tests a refused ninth colliding bin key,
including after unloading and reactivating a second physical owner.

`StockTrackingMultipleFixedFramesTest --resize-table` additionally
emits every complete packed position order after 256 incremental
inserts (16→32→64→128→256→512). Run
`python3 java/tools/reference/check_frame_index_resize.py CALX_CHECKOUT JAVA_TABLE`
to compare that output to a native C harness using the **unmodified**
SHA-verified native table runtime, with its allocator and list-only
insertion call sites supplied by the harness. Exactly 256 orders /
250,264 bytes matched, SHA-256
`24435fffc01905aff47ffdc4c0fe82c625bc16b1882fc9d096d3cdabe7ba0422`.
This proves the table resize/order operations, not a new complete Calx
server packet capture or general entity destruction.
