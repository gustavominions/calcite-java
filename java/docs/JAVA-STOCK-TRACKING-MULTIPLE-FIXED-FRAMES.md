# Native coexistence of bounded existing saved frame anchors (#1791/#1793)

A native tracking map's saved frame index is a JavaHashMap
keyed by block position, distinct from its live LinkedHashMap
of decoration entity keys. An actual fixed frame replaces its
own saved anchor's record. If the old entity key differs it
first removes that decoration, even when that key currently
also refers to another saved anchor. The new key can replace
an already existing marker without moving its insertion
position. A later ordinary frame tick can restore a marker
lost through such an entity-key collision. Packing iterates
the frame index's hash order, not its live decoration order.

The existing locked Overworld tracking fixed-frame replacement
now supports one to seven canonical distinct saved anchors in
the same actual map. No new index position or rich/banner/guest
or unproved raster data is admitted. The native default hash
table cannot resize or treeify with at most seven existing
distinct keys, so reinserting its packed bucket/chain sequence
and replacing one known key preserves its durable order. Old
duplicate entity keys are permitted only as native saved marker
keys, never as entity lookup authority. The real exclusive map
writer accepts exactly one existing-anchor replacement and
the exact native packed row order, rejecting fabricated index
growth or multi-row mutation. Existing physical frame admission,
actual due receipt, level recipients, view/range, permissions,
same cache and saved-data checkpoint/rescue CAS remain unchanged.

`StockTrackingMultipleFixedFramesTest` loads two actual fixed
frames at (4,64,4) and (1,64,4) in the same physical entity
section, with one map containing seven saved anchors (six
colliding default hash buckets). The first new runtime ID 101
collides with the second anchor's old decoration ID 101. The
native marker is temporarily replaced/removed and restored on
the actual due turn; both original same-level recipients see
the exact native sequence including silence and dirty cadence.
The other level is excluded. The other five saved anchor
records are retained; no destruction of these frames is inferred.
Actual retirement/reload allocates IDs 103 and 104; checkpoint
writes only the existing map, not the unchanged sidecar or index.
Cold rescue replay restores the exact final image and packed
anchor order, and a saved player sees the same cold native
packet. Eight saved rows, duplicate saved positions, unknown
anchor/data, named frame stack, wrong level and stale/retired
cuts remain refused.

Native `stock_tracking_multiple_fixed_frames_fixture.calx`
reads physical file-form NBT, performs ordinary native
`tick_carried_by` with actual anchor/direction and source
runtime IDs, asserts its dirty flag and packs/reads the saved
frame index to produce the exact packet witness. Native stdout
equals Java `--native-table`: 44 observations, 99,751 bytes,
SHA-256
`45cc21eedbf2d5a0718687eeba1c201c2f0165418d943ffb122dbed4c3236d14`.
Thirteen focused suites include the earlier single saved frame,
nontracking fixed frames/17 variants, actual map-family recovery
and cartography. No new index growth, frame destruction,
general physical frame mutation, cross-level tracking or terrain
drawing is represented by this slice.
