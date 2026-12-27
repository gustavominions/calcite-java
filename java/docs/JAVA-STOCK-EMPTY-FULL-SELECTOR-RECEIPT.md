# Empty FULL entity storage visibility receipts (#1789)

Native `0a957126`, `src/server/network.calx::entity_visibility_with` and
`tick_entity_chunks` distinguish visible FULL entity-storage columns from
entity-ticking columns. A visible empty entity storage slot need not
materialize any body or allocate an entity ID. Java's existing graph
lists/ticks entity columns only at loading level 31, player-view FULL
columns extend to loading level 33. Native nonempty lateral admission and
its promotion, hidden tracking, asynchronous sidecar ownership, exact ID
and private RNG order still require a separate complete implementation.

This bounded step proves the physical **empty** subset on the existing
Java published FULL cut. The actual ordinary exclusive stock vanilla,
nonrecording factory binds the receipt alongside its existing constructor
owner. Its `TicketedWorld` wrapper now delegates the existing item, pig,
and positive admitted living type count paths to the real multi-realm
owner only in the same nonrecording stock world scope. Previously the
wrapper inherited empty defaults even when the underlying cut was known.
The op/grammar and incomplete-cut refusals remain unchanged.

At the existing end-of-level owner turn, the same already-held FULL
positions are considered by publication order. At most 16 new physical
entity slots per level turn are read by the existing leased
`ItemEntityAnvil` reader, once per exact current uninterrupted demand and
publication. A valid inline empty or truly absent entity slot is a private
empty receipt; external streams, malformed/unreadable or nonempty slots
remain uncertain. A missing FULL receipt is not absence. No command does
I/O, no new tickets/storage provider/world users are acquired, and a
stable cut creates no pending sort. These synchronous bounded empty
reads are not a native asynchronous read-lane or performance claim.
A real owner admission removes any old receipt first. A withdrawal,
rehold or replacement requires the same current FULL receipt on every
query; stale proofs cannot turn an uncertain `unless` into success.

The receipt deliberately does not populate `LiveItemEntities.columns`,
entity listing, ticking, tracking, nearby-body knowledge, plugin entity
owners or constructor reservations. It only satisfies the existing
complete physical selector-cut check for a slot proved empty; the usual
opaque/rider refusals still apply to each actual body owner. Real body
motion, drops, admission and checkpoint routes remain untouched. The
production recording/replay and nonvanilla world wrappers retain the
former refusal. No generalized selector, lateral nonempty body admission,
new authorization, recipient or hidden visibility claim.

## Evidence

- `StockEmptyFullSelectorReceiptTest`: actual saved inline empty and
  absent slots; nonempty, malformed, orphan external and unheld slots
  refuse; the real existing drop creates a body after empty receipt,
  an UNKNOWN ticket expiry withdraws the isolated FULL and its rehold
  has a different receipt. A newly nonempty physical slot stays refused
  until the actual existing resident admission; no sidecar writes,
  new entity IDs/owners, ticket or movement comes from inspection.
- `StockLivingSelectorTcpTest`: two actual encrypted stock factory
  sessions x two peers. The first physical Nether cut has 81 published
  FULL columns, 25 actual entity owners, and 56 physically empty fringe
  receipts. All seven saved stock living types and the item path give
  exact count/tag/negative replies to the existing operator. The other
  peer and unsupported executor/type queries are refused. No empty
  fringe slot written. After shutdown a real saved item is placed in an
  outer FULL slot while closed; the cold second session has the same
  25 actual owners, correctly refuses incomplete `if`/`unless`/item
  counts and leaves that lateral physical saved slot unchanged. Four
  independent player saves drained. The prior factory probe failed with
  `OptionalLong.empty` even after 15 seconds; no fake absence is used.
- Stock constructor, rejected constructor, saved item/orb escape, native
  seam and physical entity sidecar/selector suites still pass. The
  actual `StockChunkViewReplayTcpTest` asserts wrapper item/pig/living
  counts stay refused during recording with playing peers; 22 ticks,
  139 owner packets, zero differences, 2/2 semantic and raw save files,
  terminal drain. No extra RNG draw or allocated ID was observed on this
  mobs-disabled private replay scope.

#1789 remains partial: general entity selection and the true nonempty
FULL-visible entity owner/hidden promotion lifecycle are still pending.
