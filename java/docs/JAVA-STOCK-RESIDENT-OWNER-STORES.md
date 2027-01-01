# stock resident owner stores

Base Java 67422c6, native 0a957126. This is storage for an existing
single-threaded world turn, not a parallel entity scheduler.

Native server/entity_regions.calx assigns unlinked rows from the owners of
their current chunks. EntityRegions.admit places new rows; barrier recomputes
homes before Entities.migrate. Existing movement does not transfer execution
mid-turn. A new layout can change a stationary row's home even if its IDs
are unchanged. Native linked rows instead follow their vehicle or leash chain.

Java loose-item UUID lookup and living resident runtime-ID lookup now use
dimension-local dense owner buckets. Only the existing physical admission
path can insert residents. The insertion-order index holds slot references,
not another copy of a body. Removing a middle slot changes the tail's slot
reference without changing its turn/save/section order. Before publication,
the same ordered-map lookup remains in use. Source-specific holders,
listing, visibility, identity, dirtiness and permission checks are unchanged.

Under the existing parallel-stock layout gate, publication places current
roots and new admission uses that layout. Actual x/z column changes stage
an existing body for the next completed barrier, even when no new layout
was published. Withdrawal, death and unload retire its slot and any staged
move. A changed layout rechecks all current rows. Unproved saved links,
jockeys and unsupported special living rows do not get a regional actor.
A root with no claim may have the layout's GLOBAL home; the separate
unpartitioned bucket is not a region. Neither index opens a chunk or grants
access. Ordinary tick, RNG, section membership and sidecar order remain
with their existing owners. The explicit immutable foreign read projects
the assigned bucket owner, not an owner guessed from the row's position;
its physical-roster, area, audience and stale-cut controls still apply.

## evidence

* Replayed the existing native foreign-cut executable (SHA-256
  50b92141e67760cfabe0eabb0f7b9a5563fb76645803f53f17de8580652e4cb2).
  Its 325 lines were byte-identical to stock-resident-foreign-cut.tsv
  (cd9efa59d0dd9d224737c07f1bfe7e799f8faae9e8c683cdb2ca47b760632340).
  That witness uses native Entities.migrate with two fixed stores, not
  an end-to-end native moving-region scheduler.
* StockResidentForeignCutTest: nine actual held item/cow roots in two
  existing forced regions. 324 frozen/post/fresh queries matched native,
  as did 108 after physical Anvil reopen. Cold admission now happens under
  an already published layout, complementing the warm prepublication
  admission. 72 positive/negative identity lookups after four physical
  withdrawals verify the dense-slot backreferences. No holder was added.
* StockItemMergeOrderOwnerTest: the existing one-region ticket layout is
  published before admission and completed through all 440 turns (11 physical
  routes). The 22 sealed native survivor records, actual section re-entry,
  count conservation, eleven withdrawals and cold reopens remain exact.
* StockResidentTurnListPhysicalTest, ResidentMergeDurabilityTest,
  WholeRegionsBarrierTest, StockLidLivingFallOwnerTest and
  StockLidItemFallOwnerTest also pass.

No new layout, tickets, teleports, body type, task worker, active cross-owner
interaction or migration proof. No claim for linked bodies, whole mixed-family
stores, foreign writes, all-worker typed completion, replay, overall #1785,
playability, or a speedup.
