# stock resident foreign spatial read cut

Source base `7b34b3a5146421247a816a528f77b526851d5f47`, pinned native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Native `Entities.begin_tick`,
`read_cut`, `found_in_cut`, `scan_found_entry` and `scan_found_remote_chunk`
read a foreign owner's before-image, not its mutable body. With a split
store, `nonlocal == remote` selects only the other owner. The search uses
feet sections, expanding X/Z by two and the lower Y by four. Traversal
is X signed, nonnegative Z before negative Z, low unsigned twenty-bit Y,
then the original section-entry order. The final AABB intersection is
strict, with the native exclude ID and kind mask.

`ResidentForeignSpatialCut` is an explicit immutable comparison read
from existing `LiveItemEntities` and `LiveResidentMobs` owners, not a
new world or actor. It uses the very same barrier-published layout used
by ordinary spawning, independent of the live row objects. Only fixed,
already-held, physically admitted ordinary loose items and quiet stock
passive bodies are projected. A complete visible column's clean saved
root roster must match the live UUID/type/column rows one-to-one. The
capture refuses unknown accessible or unadmitted columns, opaque or
unsupported residents, dirty roots, audience/player regions, rows
outside the fixed regional owners, unsupported query kinds and queries
outside the captured column envelope. It neither activates nor requests
any column; known closed columns do not contribute. Rows use the existing
cross-family section-entry stamp, actual immutable feet and body box.
A subsequent explicit close or layout publication invalidates the owner
receipt. No per-tick snapshot build, new actor, live AI consumer, transfer,
new holder or change to ordinary tick/write admission is introduced.

## Native and physical evidence

`tools/reference/stock_resident_foreign_cut_fixture.calx` uses actual
native `Entities.migrate` for fixed initial ownership, native loaded
ordinary items and stock `Mob.made` cows. `Entities.begin_tick`,
`begin_owner`, `found_in_cut`, `place` and actual `tick_next` produce
six query boxes, kinds 1/8/9 and three exclude IDs for each of two
readers. Nine rows in four signed columns include mixed kind and
section order, negative signed Z and Y, a boundary touch and an item
moving from x=-156.5 to x=-156.25 in its existing owner. The old cut
continues returning the old geometry and raw feet; a fresh cut returns
the actual moved geometry. Native fixture source SHA-256
`1f303d63bbc0099a90dba51dde47073eed5a6143a681579bceb1f8fc4288e507`,
executable SHA-256
`50b92141e67760cfabe0eabb0f7b9a5563fb76645803f53f17de8580652e4cb2`,
sealed 325-line TSV SHA-256
`cd9efa59d0dd9d224737c07f1bfe7e799f8faae9e8c683cdb2ca47b760632340`.

`StockResidentForeignCutTest` creates real physical dry FULL terrain
and entity Anvil columns, two separated forced-ticket regions using
actual `TicketedStockLevel.regionPlacement`, and existing stock item
and cow admission. All 324 ordered foreign queries plus the actual
item move line match native raw feet bits. After physical flush, old
cut reads remain stable; a fresh cut changes the item query. Another
108 fresh queries match after actual owner unload and physical Anvil
reopen. Holder and FULL demand sets remain identical; generation and
unexpected terrain writes are refused by the fixture. Stale read,
outside-envelope and unsupported kind controls are refused.

This is deliberately not a live split entity runtime. Java's existing
`RegionActors` generic immutable directory does not yet own the live
resident section stores or their native migration/read-before-image
barrier. Native `Entities.migrate` and per-owner turns need that actual
production mutable-store directory and completion ordering before an AI
consumer can combine its local live reads with foreign cuts. The fixture
has only static owners and no actor transfers, so it is not a whole
#1785, playability or performance claim.
