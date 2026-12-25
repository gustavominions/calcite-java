# ordinary departing player handoff

Native #1773 (CAL-2894), base 0a957126: the saver records each handed file
with its sequence and keeps the last UUID-keyed departing document until
the saver has written it. Login may read that held player, statistics and
advancement family rather than old files; legacy statistics that might be
migrated must still wait. See server/saving.calx record_player_save,
pending_seq_for, waiting_player and waiting_progress.

The Java production cohort now freezes the final ordinary player NBT, stats
and advancements at the handoff to its existing serial storage lane,
both at a normal disconnect and at final drain. The tick owner does no
I/O at handoff. The request can no longer be discarded or restaged after
queue acceptance. It has a wait-only, non-cancelling receipt; earlier
resident checkpoints can still run before the final save. Rejected
submission does not consume the snapshot. Validation, stale-source and
partial-write fences, ordered rescue records, and UUID reservation survive
until publication. Coupled terrain/entity edits, rejected admission and
failed transports without a valid close snapshot keep the prior paths.

The disposable CompletePlayerCheckpointTest compares the direct and queued
paths: an earlier held checkpoint (tick 50) and final family (tick 72),
six ordered journal payloads, current and previous NBT and both progress
files, then recovery after restoring all three older primaries. It checks
late mutation, duplicate handoff, cancelled wait, rejected submission,
duplicate UUID and an earlier failed checkpoint (no journal or primary
publication; unrelated reservation stays available). PreparedCohortTcpTest
exercises the real normal and shutdown cohort entry points with saved players.
These are before/after Java owner checks, not a native latency measurement.

## indexed pending generations

The same locked world owner now indexes actual queued stock save families by
verified UUID and three fixed document keys (data, statistics, advancements).
This is a bounded form of native FileSave: one resident checkpoint is allowed
in flight, followed by a departing generation. Each queued capture owns the
payload the writer will publish and a monotonically increasing local player-save
sequence. That sequence is not the native global saver counter. A latest-key
query stays reservation-local and reports only metadata; it does not grant access
to another player's data or to new login preparation.

Production resident autosaves now register before submitting their existing
serial storage requests. A rejected submission restores the handoff and only
retires its own exact record, while an earlier completed checkpoint cannot
erase the later departure. A sparse successor leaves the earlier still-pending
stats/advancement key present until its publication completes. The bounded queue
must retain the same storage executor for an overlapping predecessor and
successor. Duplicate, stale and non-FIFO attempts fail closed; the existing
UUID failure fence survives refusal, without retaining an untrusted or
partially published snapshot as a new login source.

CompletePlayerCheckpointTest now includes a held predecessor, held successor,
sparse file-key ownership, rejected checkpoint and departing submissions,
one-use capture, cross-lane refusal, and a deliberately reordered test lane
(which must leave all primary files and the rescue journal untouched). The
existing direct-vs-queued physical and cold-recovery receipts remain exact.
The real ticketed LiveRecipeBookCheckpointTest and LiveDeadPlayerCheckpointTest
exercise autosaves through the production queue, including verified admission,
stock, recipe and death persistence.

**Not implemented:** simultaneous reconnecting UUID generations, a separate
read/admission lane, legacy progress alias waiting and any reconnect served
before its previous write completes. The present admission remains deliberately
fenced. Do not label this full CAL-2894 parity or a rejoin speedup.
