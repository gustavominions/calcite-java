# Sealed fresh read-set model

The strict fresh Overworld capability remains unchanged and unwired.
Sibling publication still invalidates a strict overlapping read set.
The following is a test-only model of one legal old parallel execution,
not a new production publication path or proof of all native schedules.

`StockParallelSnapshotTraceTest` runs the actual existing
`TicketedStockChunks` worker scheduler with two platform workers,
an exclusive `SavedWorldStart` storage adapter and small valid synthetic
generation cohorts. One run observed:

    parallel:  A:load B:load B:read(0) B:begin A:read(0) A:begin A:publish B:publish
    withdrawn: A:load A:read(0) A:begin B:load B:read(0) B:begin B:withdraw A:publish

The storage lock is released between neighborhood reads and generation.
Both live workers can legally observe absence before either writes.
After A publishes, the same B neighborhood read includes saved A;
a serial execution is therefore not equivalent to the early snapshot.
The test also verifies distinct permits, individual captured game times
100 and 101, durable publication, canceled B remaining absent, and no
replacement B job until its withdrawn worker returns.

A future sealed admission would require:

- A quiescent owner dispatch or exact available-active-worker reservation.
  Take only already eligible candidates in existing distance/priority
  order, at most the available physical workers and current work budget,
  not the larger queue allowance. Never wait to fill a group.
- Exact stock generator identity and supported fresh structure-free
  inputs. Seal all absent read sets under the single save-owner monitor
  before any member publishes. Retain the original observation epoch,
  each lane's Demand/permit/time and region versions.
- Before each publication, check the current lease, permit, read set,
  original version evidence and target/sidecar absence. Only a successful
  ordinary durable **absent-to-created** commit under that monitor may
  advance the one written region's expected version for the sealed group.
  Returning an existing body, cancellation or failure is not a receipt.
  Never refresh the global stamp or unrelated region versions.
- Foreign edits (including later edits to a group's own created chunk),
  lost version evidence and uncertain writes must not be forgiven.
  Stale/refused lanes leave the group and use an ordinary independent
  read; their eventual writes get no group exemption. Keep the existing
  uncertainty fence, withdrawal lifecycle and owner-controlled admission.

`SealedReadSetReceiptModelTest` exercises both sibling creation orders,
foreign interference in a second lane's distinct read region, later
edits to a committed region, withdrawal/replacement identity, eviction,
lease fencing, and refusal of a group larger than available workers.
It models version receipts only, and never performs real sibling writes.

Both tests passed on the published 6925c45 baseline. No same-snapshot
production activation, upstream replay equivalence, sequential equivalence,
or throughput claim follows from these tests.

## Optional durable capability (not called by the live scheduler)

The storage adapter now exposes a separate `captureSealedFreshReadSets`
and `publishSealedFresh` pair. The caller must already have proved and
reserved the exact same-tick physical worker slots; the supplied count
is not independent proof of scheduler capacity. Each sealed group binds
the actual lane objects, original permits, atomic read footprints,
current Overworld storage adapter and its verified settings. The group
has a bounded, owner-monitor-confined expected-version ledger.

A lane is consumed once. An own-region version advances only when the
ordinary durable writer explicitly reports a successful absent-to-new
creation and the exact one-write region-version receipt matches.
Existing-slot returns, retries and withdrawals never acknowledge a
write. The original observation epoch stays fixed. Stale and conflicting
attempts abort the remaining group; uncertainty keeps the existing
save-owner fence. A caller abandoning a generated lane for independent
fallback must discard the sealed group, not reuse it after requerying.

`StockSealedFreshReadSetTest` passed with an actual exclusive save:
both adjacent sibling creation orders preserve exact packet/NBT/ticks;
independent strict read sets still go stale on the first publication.
It covers a foreign mutation in B's separate region, later edit to A,
existing/no-op behavior, exact lane identity, cancellation, sidecar
conflict, lease reopening, repeated same-region writes beyond the Long
boxing cache boundary (130 same-region replacements with no eviction;
the identity-comparison candidate rejected its second sibling, while
the value-comparison fix accepts both and rejects foreign invalidation),
and bounded version eviction. A deliberate
fixture failure after a real entity-sidecar publication (invalid POI
section) verifies that uncertain saves fence subsequent sibling writes.
The original parallel trace and pure receipt model still pass.

Neither the ordinary `publishFresh` policy nor live scheduling uses
this capability. A future integration belongs at the existing
`PlayerChunkWorkQueue.advance/admit` → `TicketedStockLevel.startWork`
→ `TicketedStockChunks.advance` owner reservation boundary, before
worker submission. Prove active reservations, ticket withdrawal and
progressive per-lane completion there; do not count the larger queued
flight limit as simultaneous physical slots. No throughput result or
native replay-order equivalence is claimed here.
