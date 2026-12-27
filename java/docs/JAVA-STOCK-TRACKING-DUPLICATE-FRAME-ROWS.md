# Tracking frame and banner indexes with duplicate saved positions

Native `MapData.read` in `src/world/maps.calx` reads every valid
physical row in order. The frame and banner indexes use position keys,
so repeated positions replace the stored value with the last row.
Native live banner decorations use that same position key, retaining
the original insertion position when a later banner takes its place.
However, the live frame marker uses the **entity** key, not the
position key. Reading two frame rows with different entities at the
same position can leave both old decoration keys in the live list.
During an actual frame's due turn only the last index row's old
entity marker is removed, and a new current entity marker is put.
Packing writes just the independent position indexes. The earlier
orphaned decoration disappears on a later cold read, not on the
current frame turn.

Canonical duplicate positions in these physical map lists are now
admitted by the existing fixed-frame owner. All rows still need the
strict validated stock coordinate, rotation, dye, label and other-field
profile. The collision/table-capacity proof counts the distinct
position keys, not the repeated physical rows. The raw combined source
row bound and existing pending budget remain conservative until an
actual dirty frame update packs/deduplicates the indexes. The last
physical frame row at an anchor is used for replacement and its exact
persisted native entity/rotation comparison. The exclusive CAS
accepts exactly one anchor mutation and the native packed values; a
same-value receipt does not dirty or normalize the physical file.
There is no new authority to look up or destroy entities by marker ID,
nor any new reader, recipient, terrain drawing, or general row
normalization. Existing unlocked no-drawing fences are unchanged.

`StockTrackingDuplicateFrameRowsTest` creates locked and unlocked
physical maps with two banner rows at one position (distinct names
and colors) and two frame rows at another (different old entity IDs).
Four actual fixed frames replace and insert anchors, producing eight
complete expected native packet bodies to the existing same-level
sinks; a third receiver in another level stays silent. No recipient
means raw duplicate rows survive without a checkpoint change. After
a real mutation both native position indexes pack their last values.
The earlier frame marker remains visible only in the live packet
order, while a cold holder sees the exact packed indexes without the
orphaned marker. Two exact cold packets, physical checkpoint/rescue
files, and unchanged sidecars are checked. A 32-row duplicate list
does not grow or treeify its one-key native index; malformed earlier
rows and arbitrary multi-anchor replacement are refused.
The packet expectations follow the native source operations, not a
new complete Calx server capture.
