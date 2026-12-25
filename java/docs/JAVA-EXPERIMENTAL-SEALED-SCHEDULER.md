# Experimental sealed chunk scheduler

This integration is explicitly opt-in through
`TicketedStockWorld.Spec.withSealedFreshGroups()`. Existing constructors
and the command-line server remain default-off. It is limited to the
exact structure-free stock Overworld shape, actual stock generator
owner, registered save adapter and that world's own tick codec.

After the normal completion pass, `PlayerChunkWorkQueue` may reserve a
contiguous prefix of the existing distance/loading-level/registration
order. The frontier must be quiescent (no running or withdrawing work),
and members must fit the same 5×5 box, immediate tick budget and known
fixed physical worker width, not the two-jobs-per-worker queue limit.
It never delays a single ordinary job to fill a batch. Each reserved
position retains its original Demand, distinct permit, captured
game time and individual future. The shared worker has its own
lifetime guard; while active, further work and stale-halo reloads
respect the original logical physical-slot width.

The worker captures the sealed group through the actual storage owner
monitor and runs the pure stock batch engine. Each ready output takes
the sealed durable publication path; only the existing tick owner can
admit the result, install halo state and assign ready order. A declined
capture or unsupported detached engine runs the ordinary path. A stale
receipt abandons the sealed group, and every remaining live lane
independently reloads and rereads saved inputs before ordinary
generation in admission order, retaining its original game time.
Storage diagnostics are failures, not permission to bypass the read
guard. Withdrawn lanes cannot publish and retain their outstanding
future until the worker has acknowledged them. The existing uncertain
save fence applies to both paths. No global epoch refresh or new
publication exception is added.

## Validation

`ExperimentalSealedSchedulerTest` ran with real pinned stock assets,
the existing owner work queue, fixed pool, actual saved world and pure
stock generator. The observed three-slot trace was:

    seal [(-33,31),(-32,31),(-31,31)]
    sealed-READY (-33,31)
    ordinary-load (160,160)
    sealed-STALE (-32,31)
    ordinary-load (-32,31)
    ordinary-publish (-32,31)

The third lane was withdrawn and could not re-admit while its original
worker was outstanding. Independent work could not start while the
logical slots were occupied, then became ready after the first receipt
while the second callback was held. A foreign write made the second
receipt stale, its ordinary requery observed the saved first neighbor,
and the two live lanes retained their separately captured game times
and exact owner/persisted packets. A separate real fixture failed after
a durable entity sidecar write: the first lane returned uncertainty and
the remaining ordinary load was fenced, with neither terrain written.

The existing readiness, withdrawal, halo, old parallel trace, sealed
receipt model, sealed/atomic/strict storage, blend-cache fallback, full
load, POI update and Anvil-journal regressions also passed. These checks
establish an experimental legal old concurrent interleaving, not full
native replay-order equivalence, live server performance or a promise
to enable the path by default.
