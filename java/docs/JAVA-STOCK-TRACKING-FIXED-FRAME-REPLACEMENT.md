# Native saved tracking fixed-frame marker replacement (#1791, #1793)

At native frame tracker run0 and every tenth active run,
`framed_map` supplies the actual runtime entity ID, hanging
anchor and `data_2d(direction)*90` to `MapData.tick_carried_by`,
in existing level-player order. For tracking maps, the prior
frame ID at that anchor is removed as a decoration if different,
the current frame marker is put, and the saved frame index
record is replaced. The map becomes dirty only if that record
changed. No recipient means no map tick or mutation. Ordinary
column unloading is not frame destruction.

The actual physical fixed-frame owner now carries that identity,
anchor, rotation and committed turn game time in its due map
receipt; existing stack-only immutable test bindings and
nontracking behavior remain unchanged. Production admission
adds one narrow actual tracking profile: locked Overworld map,
one canonical saved frame row at this actual fixed anchor,
no banner/guest or copied live-only marker index; map file must
be current-version and exactly match the cached canonical
saved data. No new frame position is created by this slice.
Actual held map item provenance, sidecar fixed-row gates,
entity pairing/view rules and same-level live recipient
selection are unchanged. Legacy ID-only admission still refuses
tracking maps.

The real map state updates the saved row and old/new frame
decoration after the native holder scan, before each existing
recipient send. Existing player markers are not invented.
The same data identity is shared with the saved world owner;
the map's raster never changes. The owner retains a private
before-image and queues a dirty existing map only on an
actual native row change. Normal world checkpoints and the
production final shutdown checkpoint write these existing map
records through the existing saved-data staging/rescue journal
and compare the original physical before-image; there is no
map ID allocation or index update. Exact unchanged rows
do not rewrite files. A drifted or unsupported physical map is
not overwritten. Cold saved-map read sees the replaced frame
row; actual physical entity sidecar rows stay unchanged.

`StockTrackingFixedFrameReplacementTest` loads a real fixed
frame at (4,64,4), with saved marker entity 99 and rotation 180.
The actual allocated ID 101 and WEST rotation 90 replaces it
on due run0. Both original same-level live sinks (including
far beyond entity view) receive the exact native packets,
the other dimension receives none. Run10..50 verifies native
dirty marker cadence and no extra saved write. Actual unload
and reactivation at the same physical anchor allocates 102;
the row and marker are replaced again. The original file
does not change until an actual checkpoint; restoring the old
file and reopening through the real saved-data rescue journal
recovers the exact final file and cold player map packet.
No-recipient run0 keeps entity 99 and the original file.
Wrong anchor, missing index, unlocked map, unknown data field,
banner index, named frame stack, different level, a stale
resident cut and external before-image drift remain refused.

Native `stock_tracking_fixed_frame_replacement_fixture.calx`
uses physical file-form initial/cold NBT, native direction
conversion, actual map holder/frame tick, native dirty flag
and native packet writer. Its stdout equals Java
`--native-table` byte-for-byte: 31 observations, 98,973 bytes,
SHA-256
`5703de57dd950fd5399fbe6f333c528b87c3960d88422d89b24e14b325ffb0ee`.
Thirteen focused owner, cartography, frame, map-family and
recovery suites passed. This is an existing saved-anchor
replacement only, not new frame index growth, Nether/cross-level
tracking, live drawing, physical frame destruction/rotation
interaction, nonfixed frame lifecycle, or full #1791/#1793.
