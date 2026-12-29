# CAL-3232 / D2677 — complete-turn heartbeat after a guarded save

The native supervisor's busy interval ends when the server completes a
tick, not when one synchronous save call returns. In the pinned source
`src/calcite.calx` the main loop runs `network.tick`, `sweep`, plugin
notices, keeper notification, tick-duration accounting and pacing
before calling `restarter.beat`. `src/server/restart.calx::beat` consumes
`network.take_told_busy()`: it sends the next beat immediately even
without a player after the previous wait. The supervisor clears
`busy_from` on that beat. `DISK_BUSY_S` is 150.

The previous ordinary supervised Java checkpoint sent its heartbeat
inside the partially completed cohort barrier, immediately after
`LocalCheckpoint.save` returned. The same tick still ran
`completedTick` (an actual accepted metadata autosave may wait on the
storage executor), placement publication and the whole-owner finish.
The marker could therefore clear saving grace before that same
healthy disk-bound turn finished.

The existing opt-in local holder now observes only a successfully
accepted return from the real WholeRegions turn, after its barrier,
storage work, placement and finish. It requests an opt-in callback
once at startup; other owners do not allocate a heartbeat callback or
perform another marker operation. `ChildControl.beat(false)` still
bypasses its ordinary throttle when the existing busy receipt is
outstanding. Refused/failed turns do not send completion beats. The
same existing local checkpoint roster and physical before-disk
approval are retained, including one-use callback, recording,
registry refresh and unsettled roster refusal. No player/guest
command, provider, forced termination or new save scope is enabled.

The actual supervised process fixture uses the real local checkpoint
callback and physical metadata lane with 2,300 ms delayed accepted
writes. After an explicit guarded checkpoint returns, the fixture
hands the actual storage lane a HARD metadata autosave, changes live
difficulty to EASY, and brings forward the existing cadence. The
service's normal completedTick in that very same turn waits for the
HARD receipt. At the new whole-owner callback, the physical level
contains HARD, the measured tail exceeded 1,800 ms, the one-second
external guard has not expired and the next fresh heartbeat ends
the busy period. A subsequent ordinary stalled tick causes exactly
one graceful stop, never force termination; the final younger EASY
metadata and time are exact on cold reopen. Reintroducing only the
old early-beat timing in the same live process fixture fails with
"guard expired during accepted turn tail".

The native source and its test `src/test/cal_3232.calx` define the
busy 150 message and one-shot next-beat rule. Attempting to execute
that exact native test in the pinned local compiler fails at the
unrelated std.sqlite Backup/start_backup/backup/cpu_ms API imports;
this is source-order evidence plus real Java process/physical
regression, not a fabricated native executable result. Native
remote/player/plugin save commands, plain save-all retry signaling,
plugin-world unload/snapshot, process-kill policy and full native
watchdog/supervisor integration remain outside this local cut.
