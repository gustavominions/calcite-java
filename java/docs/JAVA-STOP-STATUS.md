# CAL-2257 / #1837 — observable shutdown waits

Native target 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0; change
590e3f0b55ef0964d993ed3e252477e5c719d6b3. The upstream change
adds `Server.saves_left_for_test` in `src/server/network.calx` and
names outstanding work in the hostile/plugin-terrain test support.
The actual method lists journal removal, outstanding saver work,
per-dimension chunk and POI worker counts, entity closure and workers,
or "nothing". It is diagnostic, not a newly relaxed stop timeout.

Java's serial cohort owner has different work ownership. The real
`PreparedCohortService` records the current phase at the invocation
of each potentially blocking shutdown owner: admission stop, listener,
callbacks, peer transfers/termination, connection drain, player
storage lane collection, ticketed world owner close, recording/log
flush, accept thread join, journal checkpoint, and resource release.
Read-only status is a volatile reference and starts before world
startup. "nothing" is published after the resource scope unwinds,
including failure paths. `OnlineServer` uses this status when its
existing 30-second shutdown-hook wait expires. No timeout, journal
ordering, save eligibility, authentication, stopping sequence or
worker policy is modified. Prior public Policy constructors remain.

This is a scoped equivalent *diagnostic* for the existing Java
architecture, not a port or emulation of native asynchronous per-level
job counts. The label identifies the actual phase, not every subjob
inside that owner. The ordinary stop, test timeout and world lease
semantics are unchanged.

## Physical / cohort proof

`CohortShutdownStatusTest.java` opens a real TCP loopback listener and
the actual saved world fixture, using a verified native registry
snapshot. A stopped callback blocks on a latch; the observed stage is
"server-stopping callbacks". After it is released, the ticketed
world owner blocks at its actual `StockClockSave.flush` boundary:
the observed stage is "ticketed world owner close". Both observations
verify that the future remains incomplete, original level.dat is
unchanged, and other opens are denied by the real held world lease.
On release, the actual metadata flush publishes game time 12346,
level.dat_old is byte-identical to the prior file, stock open restores
the time, and the diagnostic reports "nothing". No clients or
authentication bypass are involved.

The registry wire snapshot was generated locally by native source
0a957126 with pinned compiler ff3db0fa and official local server
26.4.1 bundle. 288,748 bytes; SHA256
23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1,
exactly matching the Java loader's built-in expected digest.
Registry is a local test input, not part of the patch or a publishable
asset.

Actual Java candidate compilation and 9/9 targeted suites passed:
CohortShutdownStatusTest (new), TickLoopStopBoundaryTest,
ServerOwnerStopTest, PreparedLocalCohortTest, PreparedCohortTcpTest,
StockShutdownLeaveTcpTest, PreparedLoopbackServiceTest,
TickStallSnapshotTest, SavedWorldStartTest. The registry was present
for all applicable tests; actual encrypted fixture TCP peers were used
by the existing three/four-client tests. These are not official client
acceptance. See test.log and regression.log. No performance claim.

## Separate #1798 audit

Native 82f423248831bf60facb0fb72b674a00a4b1d670 batches small
plugin mailbox deliveries per recipient and tick under real
cumulative CPU/fault and carried backlog accounting. The
Java CalciteV1PlayerMail is a detached pure projection and lacks the
live ABI 92/93 mailbox owner/scheduler. Therefore the #1798 port is
still an explicit architectural gap; no disconnected helper, guessed
throttle or altered capability/fault gate was added.

## Complete actual Java close-owner diagnostic projection

CAL-2257 is a test diagnostics delta, not a new scheduler or a
supervisor. All *existing* Java shutdown owners are now named at the
actual wait boundary. The stock generation pools are per realm; the
live thread factory count reports only real closing generation
threads, independently of the mutable realm map. The synchronous
per-realm stages separately name chunk owner withdrawal, generation
drain, chunk simulation/checkpoint, entity chunks, chunk storage,
detachment and chunk-ticket publication. The ordinary OnlineWorldFactory
wrapper delegates the immutable close-status observation. A POI repair
is not a native thread in this architecture: the actual synchronous
SavedWorldStart checkpoint publishes the active realm and number of
unwritten plans (including the current one), then retires it on success
or error. No observer reads the mutable simulation maps under a lock.

The shared terrain inbox publishes one coherent packed immutable
cut: aggregate plus per-dimension queued writes/reads and the
actual active operation. Physical staged and uncollected region-pass
results remain independently visible until their owner accepts them.
This is not a sum of duplicate saves. The sole ordinary cohort
storage executor preserves the same one-thread unbounded FIFO and
counts actual accepted tasks until execution completion (or existing
shutdownNow retirement). The frozen closing connection roster counts
unfinished actual peers through their existing volatile terminal
receipt. The journal removal label is set only after the actual
healthy rescue-drain branch is taken and remains while its accepted
storage lane and checkpoint are pending. Existing stop/watchdog
timeouts, task execution and exception paths, save gates, journal CAS,
and auth/recipient permissions are unchanged.

Focused tests against the pinned actual S153 Java base:

* The real two-realm generation pool test holds one accepted worker
  in each realm, observes 1+1 then 0+1 still under the same exclusive
  world lease, releases both and sees no remaining wait; a separate
  real dirty item-sidecar monitor stalls at the synchronous
  "entity chunks" stage and the actual native-format one-item row
  publishes exactly once after release and cold reopen.
* The real cohort stop sees two then one accepted saver tasks while
  callbacks and the actual metadata owner are held. The teardown
  enters actual rescue removal with an accepted storage task still
  pending; before/after reads, original backup, exclusive
  lease, completed rescue receipt and cold time all agree.
* The real two-region read-priority fixture observes one queued
  region write and six queued reads plus an active write with exact
  per-realm counts, independently of both owner/inbox monitors;
  disjoint reads, then the second realm's active write, then no
  outstanding work. A physical completed but uncollected result
  remains named until its actual receipt is taken.
* The actual OnlineWorldFactory POI close fixture has 17 early
  physical repair plans plus a late accepted worker read; the
  lock-free observation sees an active multi-plan POI batch, no stale
  completed wait, byte-exact POI and untouched terrain, and a cold
  read of all 18 sidecars.
* The native source test's closing connection count is similarly
  observed with the existing four independently encrypted fixture
  clients held at the actual stopping callback, before any farewell;
  all four original ordered terminal and save receipts remain intact.

This covers the source change's full diagnostic purpose on the
current architecture and its actual owners. It does not invent
separate POI/entity threads where Java does not have them, add an
external native supervisor, alter timeout policy or claim general
asynchronous native storage parity.
