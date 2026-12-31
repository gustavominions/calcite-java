# ordinary random sequence pending save and native retry cadence

Native #1745 / D2576 (`ba23570f` in upstream `0a957126`)
keeps refused files pending after their journal is durable,
continues unrelated saves and retries at 1/2/4/8/16/30
seconds, with an immediate attempt on requested save/stop.
This ports the backlog for exactly one actual existing
canonical stock RNG file, not the native all-file, chunk,
entity, plugin provider or failed-journal backlog. Only the
ordinary online metadata/tick owner with real exclusive
stock rescue journal, vanilla data packs and no recording
binds this one-file policy. The direct saved-data owner,
unowned/unrecorded fixture without the ordinary storage lane,
missing/noncanonical target, and unknown identity retain the
previous contracts. No authorization or game RNG changes.

Only after two actual transient refused full file attempts
with provable unchanged prior target/stage (or provable
exact completed move followed by refused directory force)
can an initial periodic save remain pending rather than
fencing unrelated writes. Both owned temporary resources
must have cleaned up successfully. The pending object keeps
one bounded immutable physical before-image/identity, known
world/data/minecraft parent identities, one already journaled
exact intended RNG image/state and the refusal. A prior/stale
separate RNG saver cannot write through this bound owner.
The actual journal verifies its latest exact RNG record and
physical owned identity before admitting pending state or
trying it again. This bounded streaming check compares the
complete encoded latest record against the intended bytes;
where the active writer has a committed chain SHA, its full
chain must also match. A held unnamed metadata base defers
this check until its existing exact named union publication.
No full-journal allocation or checksum-only acknowledgement.

The periodic actual `OnlineWorldFactory.completedTick`
continues schedule/stopwatch, metadata, chunk, entity,
player and other saves; an unresolved RNG save never
receipts RNG dirty state or allows the drained journal to
retire. Each next real tick checks one monotonic deadline
(1,2,4,8,16,30,30... seconds, no timer or per-draw queue).
An unchanged pending RNG state reissues its complete exact
already-durable bytes without a new journal record. A newer actual
periodic/explicit handoff stages and journals the canonical complete
RNG state even if physical backoff is still in progress; a mere
retry tick never captures an unhanded live draw. While an existing
unnamed metadata base prevents exact pending-file proof, a new
handed capture remains held until its normal named-base retry.
There is no intermediate publication of obsolete pending
state, no extra RNG draw, and no accumulating per-save list.
One safe refused later attempt replaces the pending cut and
advances its delay. Unknown/permanent failure, lost/changed
source, ambiguous move, failed stage creation/cleanup or
journal failure fence normally. Pending and resumed notices
are emitted once per episode. The explicit actual stop's
checkpoint tries immediately regardless of deadline. A
still-pending owner refuses healthy close/drained rescue;
its exact journal remains available for cold recovery.

`StockRandomSequencePendingRetryTest`: both pre-move and
postmove refusal cases run two initial attempts and then
seven exact deterministic deadline checks per case
(1/2/4/8/16/30/30); each just-before deadline is silent,
including an ordinary periodic checkpoint. The unchanged
retry retains only its one journal row; a newer actual checkpoint
after a draw adds precisely one fresh row before any new write
attempt, and following refusals keep that latest row. Actual independent command saves proceed;
a stale duplicate RNG saver is clean-refused and journal
retirement is blocked while even a moved pending image
matches. Final receipt and cold recovery after removing the
physical RNG target show exactly the latest RNG state.

A real optional journal compaction retains the pending row
across 14 independent actual command saves. A separate
actual >8MiB source and real level/clock stage hold an
unnamed journal: retry at its deadline performs no write;
ordinary independent command save and newer RNG handoff occur;
actual named journal-5 union retains the previous pending
raw bytes. Resuming the same due retry journals and saves
the newest exact handed state; cold restoration matches.
Four refusal controls cover CRC-valid same-sized source journal
change, changed physical target, same-byte foreign inode during
newer backoff capture and unresolved forced close;
no unsafe attempted replacement or healthy retirement, and
forced-close retained journal restores exact newest bytes
on cold startup.

With pinned 26.4.1 play assets, two actual ordinary
`OnlineWorldFactory` owners exercise the production tick
lane: initial periodic save remains pending while actual
HARD difficulty level metadata and independent command
storage are written. One owner retries after a later real
monotonic tick; the other actual closing owner immediately
tries before a scheduled retry is needed. Both continue to
healthy save and cold exact RNG state. Failure injection is
controlled at actual fully staged/known moved file boundaries;
not hardware disk exhaustion or power loss. Native broad
all-file and failed-journal queues, stop while journal itself
fails, nonordinary providers/recorded worlds and all other
file classes remain outside. #1745 remains partial.
