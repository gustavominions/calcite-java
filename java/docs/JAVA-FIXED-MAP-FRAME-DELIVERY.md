# Passive stock fixed-frame map delivery

The native hanging tracker calls framed_map on every tenth actual tracker
run. It uses the frame's own filled_map saved ID and the same world-owned
MapData as player inventory ticks. The native recipients are all the
players in the frame's level, including those not tracking its entity,
not all connected players and not necessarily map holders.

This patch provides the world map owner callback and admission check for
the real fixed frame owner. It accepts one canonical MAP_ID-only stock
filled map. Its actual saved map must be locked and nontracking,
without frame rows or guest marks, with canonical saved decorations and
no previously refused or changed runtime decoration state. Tracking
frames need a mutable frame marker/index, unlocked maps may need actual
raster drawing, and neither can be manufactured from saved-only data.
The fixed frame owner supplies the due tracker run separately.

The ordinary actual carrier lifetime registers its already-authorized
peer sink. Each admitted frame tick snapshots the actual active
carrier poses and inventories, selects only known packet sinks in the
frame level, and shares the ordinary map holding state (including the
native skip-after-removal and settled-frame holder loop).
A frame recipient who does not hold the map still gets its raster;
the frame does not add player or frame icons in this nontracking
subset. Native dirty-decoration scheduling and successful-send
acknowledgement are shared with ordinary inventory updates. Closed,
unknown-pose and unrelated-level peers cannot receive the frame packet.
No client data, arbitrary coordinates or map receipt authority are added.

StockFixedMapFrameDeliveryTest uses real saved map files with 16,384
nonzero-pattern pixels and real ordinary inventory/recipient owners.
Two same-level recipient identities (one initially carrying the map),
a third in the End, hidden-equipment transitions, inventory changes,
dimension travel and actual closure are exercised. It verifies that
invalid map sources and unrelated dimensions receive no frame packets,
and the original physical map files are unchanged.

The isolated native fixture stock_fixed_map_frame_delivery_fixture.calx
calls actual MapData.tick_carried_by with a frame tuple, inventory ticks
and the native settled shortcut, then real update_for/packet writers.
108 ordered emitted/silent observations match byte-for-byte (526,339
bytes). Its scope is the map owner callback; the separate fixed frame
owner integration proves the physical admission and tracker cadence.

Native/Java SHA-256: `7ecb6c801d44e4f4e33141a5df188c472b55b4623deb714fc577c2b1ce98ef22`.

The later [passive unlocked fixed-map frame cut](JAVA-PASSIVE-UNLOCKED-FRAME-MAP.md)
extends the saved-only frame path only when actual current hand owners
cannot enter native drawing. The scope of this original witness and
its bytes remain unchanged.
