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
