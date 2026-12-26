# Stock cartography table: actual scale and saved-only lock results

The real stock cartography owner now accepts paper for a filled map where
saved scale is below 4 and the source is unlocked, using the pinned
`extendable_maps` tag (only filled_map). Glass pane produces a LOCK
preview only for an unlocked, non-tracking saved source without frame
rows or guest marks, canonical banner data, and no prior refused raster
or changed runtime decoration state. Native lock copies current raster,
decorations and banners, so a source whose real drawing/markers cannot
be established must not be locked from stale saved data.

Only the server's actual cartography result slot 2 may write and hash
the one-map SCALE/LOCK preview. The crafting table accepts only SCALE as
before. Normal inventory, saved, incoming and creative codecs remain
unchanged. A new persistent map ID is allocated through the actual
world map family writer only after an empty cursor or whole inventory
destination is established. Input consumption and the existing
same-tick native cartography sound follow committed insertion.
The exact pre-existing saved exploration target receipt (ID, key, value)
can be copied to the newly allocated ID only after an actual inventory
or cursor insertion; unproven decorations cannot gain authority.
Existing clone results retain their own whole-only behavior.

A full destination is conservatively refused without allocating or
changing the preview, unlike native's specific CAL-1069 retained-made
result following failed quick-move. Result throw/hotbar swap, source
with live unproved drawing or tracking/frame state, guest marks,
full mutable map drawing and other unsupported routes remain out.

`StockCartographyPostprocessOwnerTest` drives actual Anvil block use,
real persisted maps and player inventory, ordinary station SWAP,
right cursor LOCK / reverse full QUICK_MOVE SCALE, ordinary close
and actual carrier packet. It proves no ID allocation on full
destination/THROW, normal/saved/creative ingress and crafting-LOCK
refusal, correct new index and ID, unchanged physical source,
cold reopen, exact sound, locked source rejection and stale-raster
lock refusal. Nonzero saved pixel values survive LOCK and are cleared
by SCALE; center/scale are native. The existing exploration target
is carried to the real new inventory stack.

The isolated native fixture `stock_cartography_postprocess_fixture.calx`
uses actual Menu.click, native ItemCodecs/Streams, exact stock
extendable_maps binding, native map postprocessing receipt,
MapData.locked_copy/scaled and tick_carried_by/update_for. Compare
native stdout with Java --native-table using the pinned bundle and
registry export. Both 12-line outputs are identical (66,620 bytes;
SHA-256 `728a1db85ed0ec610dc5587b77fe7cb85f0e48f73b6b9108407ab95f33632630`).
The fixture and test do not claim whole-server completeness or TPS.
