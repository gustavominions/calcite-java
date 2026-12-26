# Passive fixed frames: stock map item variants

The held physical fixed-frame admission now recognizes all 17 exact
stock filled MapItem classes from the pinned native source, not merely
the classic `filled_map`. The map stack must still be ordinary
MAP_ID-only with a valid nonnegative ID and an eligible actual saved
map. It is normalized to one item, as the native `frame_item_read`
does. The saved map gate remains locked, nontracking, unmodified
saved-only, no saved frame/guest markers. Unlocked drawing, live
tracking markers, unsupported naming and nonfixed interactions
are not admitted.

The passive committed resident tracker still ticks such a map only at
run 0 and every tenth active run, with no change to its recipient
scope. The shared real world map state uses the frame's exact item
registry ID plus map ID to test a recipient's actual current inventory.
Another MapItem with the same numeric map ID does not count as holding
that frame's item. Both peers in the frame's actual level receive
ordinary map updates when due, including a peer outside entity viewing
distance. Other-level peers do not become recipients.

`StockFixedMapFrameEndToEndTest` retains the classic fixed-map test and
exercises the 16 other variants from physical entity and player save
files. Each case uses an actual same-level recipient holding the exact
variant and a far same-level one holding the classic item with the same
map ID; a third peer is in the End. Actual frame pairing, initial
inventory updates and six due map turns follow the real resident owner.
Idle and stale cuts, withdrawn/unlisted frames and retired owners do
not advance the run. A live tracking map, an unlocked map and a named
map frame stay unadmitted. The original map file and entity sidecar
remain byte-identical.

The narrow native fixture `stock_fixed_map_variant_frames_fixture.calx`
uses the actual native item codec and count normalization,
`Hanging.load_onto`, `Tracker.add_entity_at_with`, native nondefault
metadata and map packet writers, plus `MapData.tick_carried_by` and
`update_for` with real variant and classic-holder item identities.
Compare its stdout with the Java test's `--native-variants` output:
304 lines, 1,580,893 bytes, SHA-256
`abeebecf7e049feb8d5d8b85cc8271a7de06337173d76c717beb709d7ea49cac`.
This is the passive fixed MapItem variant path, not new frame
interaction/persistence, unrestricted map updates or full playability.

The later [passive unlocked fixed-map frame cut](JAVA-PASSIVE-UNLOCKED-FRAME-MAP.md)
extends the saved-only frame path only when actual current hand owners
cannot enter native drawing. The scope of this original witness and
its bytes remain unchanged.
