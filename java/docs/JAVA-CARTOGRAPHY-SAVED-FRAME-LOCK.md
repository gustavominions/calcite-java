# Native saved-frame decoration lifecycle in a cartography LOCK

Native `MapData.locked_copy` copies its current ordered decorations
(including saved frame icons), banners and raster, but does **not**
copy the frame index. The durable packed new map therefore has no
`frames` list, while the existing native live map keeps the copied
icons. After a true cold reopen the new map has no old frame icons.

The ordinary stock cartography LOCK now handles this actual life
distinction for a canonical saved-only source. This initial cut
used unique canonical saved frame position/ID rows; the later
[JAVA-CARTOGRAPHY-NUMERIC-SAVED-FRAME-LOCK.md](JAVA-CARTOGRAPHY-NUMERIC-SAVED-FRAME-LOCK.md)
proves bounded native numeric rows and replacements. Both require
a stock map dimension, valid unchanged bounded saved projection, at most one
canonical literal saved banner, no guest marks, no previously
observed physical frame source and no unproved draw. Saved frame IDs
remain only decoration keys, never a live entity admission. Other
frame/label/order combinations remain refused. The existing actual
map allocation writes the native locked raster/banner data and
omits the frame index. Only the scoped real cartography result path
installs the immutable copied decoration projection in the fresh
map's actual live world owner; no file or marker authority is added.
An identity mismatch fails closed. Ordinary holder ticks use this
projection and the existing recipient rules. It remains for this
map life, not for an individual holder. The physical fixed-frame
admission predicate stays closed for a map with this transient
copied projection. A real cold world reopen reads only the actual
durable map, so no runtime projection is recreated.

`StockCartographyTrackingLockOwnerTest` adds fresh tracking,
passive tracking and nontracking saved-frame map sources with three
canonical frame rows. The real FULL Anvil cartography table, actual
saved player and map files, and actual result-take owner create map
4 only. The passive case first makes and retains map 4 with a full
inventory; repeated full attempts spend nothing, and a later real
take inserts that same ID. The original saved map is unchanged.
The actual live holder packet contains all three old frame icons;
closing/rejoining an ordinary holder keeps them in that map life.
A cold reopened map and saved player packet contains none. An actual
observed physical frame sidecar source, a changed runtime projection
or malformed raw frame row still produces no result. The cold map's
ordinary existing frame gate is not broadened.

The native fixture `stock_cartography_saved_frame_lock_fixture.calx`
uses the actual native menu, retained-result semantics,
`MapData.locked_copy`, `pack` and `read`, native decoration count
and map packet writers. It asserts the absence of the packed frame
index and the real live/cold frame-icon counts. Compare with Java
`--native-frames` stdout: 21 lines, 198,282 bytes, SHA-256
`b12135610d8cfd2fa53b71ab630d6af09ed2fa71003fc2874076ad9bb6bf249b`.
The previous literal and rich-banner LOCK witnesses remain exact.
This is a saved icon copy lifetime, not live frame marker
mutation, physical frame admission, guest marks or mutable raster
drawing.
