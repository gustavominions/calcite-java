# Stock locked tracking frame markers in Nether and End

Calx `src/server/network.calx`, `framed_map`, passes the physical
level's current game time and `data_2d(h.dir) * 90` to
`MapData.tick_carried_by`, not the item's display rotation or a
recipient's local clock. The native `MapData.rotation` in
`src/world/maps.calx` derives an in-level Nether marker from the
wrapped signed 32-bit time/10 calculation. Other stock dimensions,
and even Nether's cold saved marker (read with `in_level=false`),
use the stored direction's ordinary rotation. The spinning marker does
not change the saved index's position/rotation/entity fields.

The existing physical fixed-frame owner now accepts the map's matching
stock Nether or End dimension as well as Overworld. This includes
canonical existing-anchor replacement and the same bounded physical
index insertion path (with tentative reservations). It uses the
authoritative time already present on the actual due frame receipt.
No cross-realm tracking admission, copied LIVE marker projection,
guest decoration, mutable raster, frame damage/destruction, or change
to the existing recipient list is introduced.

`StockTrackingFixedFrameDimensionsTest` activates twelve physical
fixed frames (both ordinary/glow types, six facings per realm), six
empty and six prior saved map indexes. No same-level recipient means
no mutation. A real peer from the wrong realm receives no packet and
a mismatching tracking map is refused. Two actual same-level sinks
receive exactly 72 complete packet bodies at the native dirty cadence
including the wrapped-time boundary; End remains direction-based.
Clock receipts deliberately differ between the actual frame and its
recipient. Maps are checkpointed and cold-rescued with exact saved
images and unchanged entity sidecars; twelve cold inventory packets
verify the saved, non-live FRAME rotation. Packet expectations use
native source-derived field and cadence calculations, not a new
complete native server capture.
