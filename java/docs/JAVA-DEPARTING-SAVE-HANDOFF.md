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

## kept departure source

Port the kept UUID branch of native waiting_player/waiting_progress through
the actual indexed departing family. The world owner can privately issue
an exact-generation read receipt only to its original verified reservation.
The receipt uses the bounded current NBT reader and the same strictly
validated current progress codecs as the physical writer; it never locates
a legacy filename or substitutes older on-disk data for malformed held bytes.
The receipt is checked both before and after decoding, and becomes invalid on
retirement, lease closure or any failure fence. An unfinished predecessor's
unkept progress rejects the receipt until that key is done, as native
wait_player must wait before it can read an unkept document. Empty progress
means the departing family did not keep that document, not that the file
is absent on disk.

CompletePlayerCheckpointTest holds both actual serial writes and verifies
the latest receipt while the terminal writer is already blocked on the
world I/O monitor. It compares the redecoded NBT and both progress trees to
the later physical file reads; same-UUID alternate results, foreign
prepared NBT, embedded UUID mismatch, stale and failed receipts, malformed
held progress and sparse earlier progress are refused. Exact direct/queued
journal payloads, old files and interrupted cold restore still match.
No new login path calls this receipt and it does no publication: separate
read/admission ownership and a chain of same-UUID reconnect generations are
still required. No admission, legacy migration, save timing or performance
change is asserted here.

## ordinary stop drains all handed player files

D2664 says a stop waits for the same per-file saves in their issued order.
The native `Saving.wait` releases held work, waits for every answer and
clears its pending file index only then. The Java cohort already has its
ordered storage lane, but a completed terminal-refusal future used to retire
a slot even if an earlier accepted resident checkpoint was not finished.
On stop it also only collected the terminal future. It now preserves the
slot until the predecessor receipt settles, drains and reports that receipt
independently when stopping (even if the peer or final write failed), and
keeps the final immutable handoff pipelined behind earlier work.

The exclusive saved-world lease rejects premature close while any indexed
player family is pending. A caller must drain on the existing storage lane,
not wait inside the world I/O monitor needed by that lane. The reservation
monitor also prevents a new family racing into an otherwise empty lease
during retirement. Premature close neither closes the lease nor discards a
capture. No authentication, current-UUID, replay, coupled-save or failed-save
gate was relaxed; PLAY after reconnect remains gated on the actual previous
durable acknowledgement.

`CompletePlayerCheckpointTest` adds a local no-journal case with an actual
verified reservation, held earlier resident capture and later departure.
Against baseline `364ba53`'s pre-change owner a close with both writes held
was accepted (failing the test). The candidate refuses close both before
and after the earlier writer completes, preserves the exclusive physical
session lock and the old files, then writes both generations and permits
close. On cold reopen the four files are byte-for-byte unchanged since the
actual final publication: previous and current NBT, current statistics and
advancements. The prior pose is 8.625 and the latest 8.875; the jump statistic
is respectively 8 and 13. The previous NBT is exactly the first published
513-byte file, and the latest primary is 222 bytes in the witness run.

Run the test with `--local-save-witness <folder>` to export its actual
ordered player file images. The accompanying
`tools/reference/ordinary_player_stop_fixture.calx` ran the real native
`Saving.start/hold/save/wait` path using pinned d41d6e11, handing six
independently decoded NBT/statistics/advancement requests from the same
images (the statistics codec takes the inner `stats` members). All six
native receipts are issued before the wait, and all four physical decoded
cold documents equal the Java witness afterward, including the exact
previous NBT content. Native and Java gzip encodings are not asserted to
be byte-identical to one another. The full checkpoint suite, real
encrypted CONFIG ACK/rejoin witness, local cohort, and encrypted three-peer
TCP cohort warm/cold save suites also passed.

Nonblocking PLAY admission before a predecessor's physical write,
multiple concurrent generations of one UUID, migration of legacy-name
statistics and native failed-file retry lifetime remain outside this slice.
