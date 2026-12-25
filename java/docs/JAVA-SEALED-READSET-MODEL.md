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
