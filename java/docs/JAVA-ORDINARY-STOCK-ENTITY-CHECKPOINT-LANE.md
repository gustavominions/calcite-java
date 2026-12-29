# ordinary stock entity checkpoint handoff

Native 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0, D2679 (#1811)
and the existing native `server.entity_io` WriteBatch/Sync owner.
Java already had a physical ordinary terrain inbox and separate metadata
target publication. Its periodic owner nevertheless serialized every
entity-sidecar write on the tick thread. An immutable entity-sidecar cut
can instead use the independent existing ItemEntityAnvil physical monitor,
without taking the terrain write monitor or exposing a speculative saved
body.

Only the actual unrecorded, unsupervised, plugin-free, numeric-loopback
ordinary server without a rescue journal selects the lane. The existing
exclusive initialized vanilla saved-world lease and no-peer roster are
rechecked at handoff; managed/provider, declared, PREGEN and recovery
owners stay on their existing routes. Exactly one existing stock dimension
with dirty resident sidecars (at most 16 slots) can submit a one-use live
owner image. All roots are already-present inline, nonempty and keep the
same ordered UUID/type identities, with no passengers, deletion, transfers
or new entity roots. The preflight compares original physical bytes,
refuses external/orphan sidecars, limits each original/updated NBT to
512 KiB and total encoded input retention to 16 MiB. Unsupported cuts
use the original synchronous owner. No new physical write mode or
force policy is selected.

The worker rechecks that complete exact cut and the current lease, uses
the actual existing ItemEntityAnvil.compare/write/force/close, and returns
only the definitive result. It never reads mutable bodies or clears
their dirty flags. The tick owner retains pending source identities and
tracks later additions even to already-dirty columns, accepting all
returned baselines together only after exact holder and result checks.
The physical lease token remains held until definitive live-owner
acceptance/refusal, even after a successful worker future. A direct
save/withdrawal drains the earlier receipt first; no lease close
while handed. Interrupting a collector waits for its single
definitive receipt and restores interruption. Failure retains the dirty
generation, cancels any unjournaled staged metadata and fences uncertainty
after the physical write begins. No recapture/retry of a failed accepted
periodic receipt as if it had succeeded.

The actual periodic coordinator still captures the original tick metadata
and all preceding ordinary checkpoint families. It stages metadata at
that cut but neither publishes nor acknowledges the target files until
the live sidecar owner accepts its definitive prior receipt. The
actual StockClockSave plan also binds that exact preceding entity token
and refuses direct premature physical publication, including after
a worker completed or refused; a later entity capture may not overtake
an existing staged metadata plan. Local
explicit checkpoint and shutdown drain; replay, journaled, supervised,
guest/plugin and unsupported paths retain the original order and behavior.

OnlineEntityCheckpointLaneTest holds the physical writable MCA descriptor
after its actual compare and before its payload write. Two existing
forced stock body slots and unrelated saved entity row remain unchanged
during the cut. The real OnlineWorldFactory cadence returns, two complete
later world ticks accrue, the lease refuses premature close, and the
physical accepted sidecars retain only the earlier increment. level.dat
remains unchanged even after the physical worker finishes, until owner
collection. Direct premature publication of the actual staged physical
metadata plan refuses on both the successful-worker and stale-worker
cuts. Exact captured HARD time/backup, later EASY time and +2
post-capture age, final two raw NBT images and unrelated sidecar survive
cold reopen. A queued worker with an altered physical before-image
refuses its whole checkpoint; the changed row, unrelated sibling and
original metadata are unchanged after cold open. Reintroducing the
previous synchronous entity checkpoint in the same fixture fails the
physical overlap witness.

The pinned direct Calx fixture stock_entity_checkpoint_fixture.calx
uses the actual native server.entity_io state and RegionStorage.
WriteBatch hands two already-present images, actual physical disk holds
the old ages 10/20 until native Sync, then 11/21, then a second exact
WriteBatch/Sync and cold read 13/23 (resource SHA-256
96bb3d58bf56ae1bf71e80e6357651fe780f2252918a79f9778ca8ef3a5e347a).
Optional proof mode consumes the three actual Java physical MCA copies
from OnlineEntityCheckpointLaneTest's output directory (held, accepted,
cold) and independently writes and cold-reads both complete NBT
compounds through the pinned native owner. A real run had ages 19/27,
20/28, 22/30; all six complete physical native tags and the three
observed rows match Java, native/Java row SHA-256
0b23ab0758f8cd072032ae7d91cc0c0d0ee8ced89b963e9c9f887695effed.
The startup ages vary with real holder timing, so the Java fixture checks
actual increments rather than fixing absolute tick counts.

This is not full native #1811: the general terrain FULL/tick checkpoint
remains synchronous under its existing world monitor, as do coupled
entity moves, clears/new roots, multiple dirty dimensions, provider and
rescue writes. Native held-write reads before physical publication,
coalescing and all-family asynchronous full-save ownership remain
unported. No TPS or speedup factor is claimed.
