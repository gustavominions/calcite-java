# CAL-3250 (#1845): physical rescue receipt before an ordinary local restart

The native revision `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` changes
the hot seal boundary. In `src/server/network.calx::seal_world`, all
ordinary Anvil level stores are sealed before the journal is retired.
If a store reports a lost save, `save_lost` stops the seal before
journal retirement, and `restart_refused` explains the refusal.
`src/server/chunk_jobs.calx::tell_lost` and the entity I/O
`Ask.Seal` report loss without waiting for another request.
Native `src/test/cal_2864.calx::told_by_itself` exercises region
eviction and seal failures, plus entity writes still held by a batch.

The Java local holder is an ordinary cold restart of the same installed
application, not native hot adoption. In the actual cohort stop path,
a clean exit formerly ignored the boolean from
`SavedWorldStart.checkpointDrainedRescue`. The local holder could thus
accept a restart request after an unproven or incomplete physical save
as if it had received a clean rescue receipt.

The cohort now observes the physical checkpoint result. After the
actual per-dimension owners close, it drains the peer executor and the
shared storage executor (in the same order as their existing
resource scope), before attempting a rescue checkpoint. The completion
distinguishes rescue not configured, retired, and retained. Ordinary
stop can still finish successfully with a retained journal, to be
recovered by a subsequent explicitly chosen cold start. The existing
trusted local holder refuses to publish a restart marker for a pending
restart when the receipt is retained. It clears that request and
returns a failure through the ordinary server stop path. A concurrent
stop still takes precedence. No marker is emitted on a failed close.

Because Java's checkpoint can be refused for an oversized or otherwise
unproven journal even without proven disk loss, this gate deliberately
fails closed in that situation. It is not an assertion that the native
cold restart refuses every retained journal. No journal mutation,
external provider, process handoff, listener/connection adoption,
executable replacement, supervisor, or new permission is introduced.

Evidence:
- `HeldRescueRestartFenceTest` uses a real local holder and child JVMs
  running the production cohort and real stock chunk storage. A healthy
  restart spans two distinct children and retires the journal after
  the exact physical save. A delayed real write on the cohort storage
  lane is also drained before that receipt and restart.
- In a disposable lost-write fixture, the prior physical Anvil image
  is restored after a real owner edit and region-file close, without
  modifying the actual journal. A requested restart is refused with
  one child and retained journal; an ordinary stop with the same loss
  still exits successfully. A real owner close failure after the
  physical loss likewise refuses the restart. All retained cases cold
  recover the exact captured new NBT. These are fault fixtures, not
  modifications of any existing user's save.
- `tools/reference/reproduce-rescue-restart-refusal.sh` executes the
  native exact `hot_restart_refused` / `restart_refused` functions
  from the pinned source against the isolated clean/lost state.
  All four rows (both native transfer choices) preserve the exact
  refusal reason on loss and permit the clean state. SHA-256:
  `bfb14982795c51518b461409a2a28d457a22c16056d2732a1230bf020cfb7570`.
  The fixture intentionally does not claim to run the native hot
  restart or its live I/O threads; the physical Java owner tests
  independently exercise the actual ordinary stop and restart receipt.
- Existing `OnlineRescueCheckpointTest`, `RescueCheckpointImageTest`,
  and `HeldConsoleRestartTest` passed, including stale journal refusals,
  ordinary clean/failed checkpoint, stop during save, and clean
  restart from the real console.

Partial source behavior only; hot-restart seal and provider handoff
remain unavailable.
