# Ordinary scheduled and stopwatch pending saved files

Native CAL-2891 / D2576 source revision
[ba23570f](https://github.com/ellipog/calcite/commit/ba23570f):
`server/saving.calx` `Owed` keeps the newest file image which failed
after the journal and retries with 1 second exponentially increased
to 30 seconds. `Save.Data` writes pre-encoded current saved bytes;
a failed target may not make a later valid independent save fail.

The existing exclusive ordinary online owner now uses the previously
proved random-sequence file reissue for exactly two additional native
files: `data/minecraft/scheduled_events.dat` and
`data/minecraft/stopwatches.dat`. Both old and intended envelopes must
be current and native-shaped (canonical function/tag timer events,
canonical stopwatch identifiers and elapsed i64 values). Only their
sole bound owner can stage. Verify the original parent identities and
existing complete target bytes/inode/time, exact newly staged bytes,
and the latest durable named journal through its full committed source
and retained record proof. A known transient unsuccessful move, or
known completed exact move with refused directory fence, restages the
whole file; a second verified refusal may retain it for the live
monotonic retry. No unknown/foreign source, absent prior, arbitrary
filename, provider or failed journal batch obtains a new admission.

The newest actual periodic save during physical backoff gets its complete
verified bytes into the durable journal immediately, without attempting
the target move or resetting the physical retry schedule. Mere retry
ticks never capture a younger unhanded live state. On acceptance, clear
only the matching live dirty generation. Named compaction retains both
exact pending records; a held metadata base keeps the prior exact fence
and does not permit a stale record proof. Independent file and metadata
saves proceed; full journal retirement, emergency local player drain
and lease close cannot ignore either pending file. Forced ordinary
checkpoint attempts the exact pending file and retains the journal on
refusal. This was originally a two-file extension; the RNG owner's
identical latest-handed semantics are verified below.

Verified actual two-file controls: initial two injected transient
move/directory-fence refusals (schedule pre-move old file and stopwatch
postmove exact staged inode), 1/2/4/8/16/30/30 deadlines, newer actual
capture gets a fresh durable raw record before physical retry, and an
unhanded younger state remains dirty. Nine independent actual command
saves; exact named journal compaction of both pending records; fresh
cold recovery of their actual durable bytes. A newer actual checkpoint
during backoff with neither target retried survives a retained-journal
close and exact cold recovery. Same-byte foreign inode refuses before
retry and keeps the existing sticky source fence. Actual
`OnlineWorldFactory` autosave with two pending files, independent
difficulty/level and command-storage save, real later tick retry and
exact cold restore. The fault witnesses are explicit transient-refusal
injections at real file stages, not claims of observed kernel EAGAIN.

This is the fixed ordinary `Save.Data` slice of CAL-2891/D2576. Native
all-file/player/level/failed-journal batch queue, provider state,
written-past stop and recovery remain outside this change; source
behavior compared to exact upstream commit, not a new complete native
server execution or whole-revision closure.

## complete ordinary typed three-file handed cut

On the baseline the existing schedule and stopwatch owners honored
D2576's latest handed snapshot, but the bound RNG owner silently
returned from a new periodic checkpoint during a pending file's backoff.
Its retry later drew from whatever live state existed then. A crash
before that retry could restore an older RNG state even when the two
other actual file checkpoints had already handed their new state.

The RNG owner now uses its own explicit type-checked entry to the
established exact saved-data refresh, sharing the same physical parent,
prior file identity, temporary ownership, canonical encoding and durable
committed-journal proof without granting another owner or filename. A
new handoff updates the sole captured complete state and its durable raw
record without trying the refused physical file or altering the retry
deadline. A pending retry issues only the latest actual handed snapshot,
and clears live dirty state only if that exact captured state equals it.
An existing unnamed held base still prevents the exact pending-file
proof; a new handed snapshot in that previously excluded test cut stays
held until ordinary named-base retry. No new later record can bypass an
unnamed base.

`StockOrdinaryAncillaryPendingRetryTest` now exercises three real typed
owners in one exclusive world: schedule, random sequences and stopwatch.
The baseline failed "newest handed row not durable during backoff:
data/minecraft/random_sequences.dat". The candidate keeps all six
actual journal records (two per key) while the three preexisting target
images remain unchanged, makes no additional physical attempts before
the deadline, excludes a younger unhanded RNG draw/event/watch, and
recovers all three latest complete raw files cold. The actual latest
Java witness contains 169 bytes of schedule, 116 RNG and 107 stopwatch
metadata for this run. The RNG cadence suite verifies both pre-move and
postmove failures, retained dirty younger state, explicit next handoff,
same-byte different-inode refusal during backoff refresh, named compaction
and held-base naming, plus the real online later-tick and stop retry.
The existing schedule/stopwatch online and close evidence is preserved.

The optional `--three-file-witness <folder>` exports both actual handed
raw families for the native comparison. This completes newest-handed
behavior of these three typed ordinary files only. Journal batch
atomicity across every autosave family, wider retry, provider, and native
full base/prune semantics are unchanged; #1745 and #1748 remain partial.

The exact native companion
`tools/reference/ordinary_three_pending_files_fixture.calx` ran with pinned
Calx d41d6e11. It feeds the six decoded Java witness documents through
the real `Saving.start/open_journal/Save.Data` owner, physically obstructs
the world data directory using a disposable regular file, and waits for
the two actual handoffs. The real native journal contains both records
for each of the three keys, newest decoded payloads equal the Java
witness, and exactly three file writes remain pending with no journal
records missing. Removing only the fixture obstruction and asking the
actual saver to catch up writes all three latest envelopes; native cold
decoded NBT equals the Java witness, with no claim of raw gzip equality
between implementations. Unlike the Java transient-move witness, this
is a native physical directory-obstruction test, not a native
same-filesystem fence-failure injection.
