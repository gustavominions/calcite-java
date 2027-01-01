# Ordinary entity save capture and receipt

The actual ordinary entity-region writer now captures the whole input before
opening a writable MCA: source snapshots, actual store, issue generation,
timestamp and journal identity; compressed target rows in the prior X/Z order;
exact clear witnesses for already present slots; and immutable decoded targets.
A known clear contributes a null record, while an empty absent slot contributes
none. Capture does not append, open/create a writable region, change its
timestamp, publish a dirty baseline or acknowledge a live tick. Callers of the
journal-record view get copies, not the bytes the writer will put on disk.

The existing scalar writer publishes the same capture without re-encoding.
A separately held capture repeats the full source comparison, including
absent no-op members, before opening a writable region. Ordinary writable
preflight, exact clear recheck, journal-before-write, normal versus deferred
force, and close behavior are unchanged. The same immediate synchronized
scalar call does not add a redundant all-source comparison. A cut belongs
to one store; issuing a cut retires that generation, including on a failed
attempt. A successful physical receipt can be accepted only once for that
cut and only while still current. No rescue/provider or player ownership
is granted. An ordinary capture records logical source digests, not a new
promise about external file identity. The existing live entity checkpoint
already freezes row membership and accounts for younger dirty columns
with a separate tick-owner acknowledgement; coverage is not extended.
The new cut does not yet join multiple dimensions or the complete save_all
journal generation.

Physical evidence on base 6785146 and pinned source 0a957126:

* Five ordered update/clear rows across a six-slot region preserve native
  sector/clear barriers, timestamps and cold bodies. Input maps and copied
  compressed bytes were changed after capture without changing the published
  image. Capturing created no file and did not call the journal or write
  callback. Stale/foreign/duplicate cuts and receipts were refused.
* Two existing item slots exactly reproduced the frozen native entity_io
  handoff transcript (10/20 while held, 11/21 upon publication, 13/23 after
  the second cut and cold reopen). This is comparison to the pinned native
  fixture; no fresh native execution or compressed-byte comparison against
  another zlib implementation is claimed.
* The real online checkpoint retained two subsequent simulation ticks while
  the old physical write was held. The stale-source case left the sibling and
  metadata unchanged. Paused two-dimension cold recovery, ordinary coalesced
  region writes and expiry tombstone tests also passed. No timing claim.
