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
refusal. Previous random-sequence reissue behavior remains unchanged.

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
