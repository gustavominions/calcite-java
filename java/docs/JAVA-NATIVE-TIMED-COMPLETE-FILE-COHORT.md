# native complete ordinary clock/rule and saved-file recovery

CAL-3121 (#1751) and CAL-2953/D2667 (#1795), native 0a957126,
`storage/rescue.calx::world_file, older_than_world, recover_with,
write_again` and `storage/world.calx::replace_file`. The actual
ordinary Java `StockClockSave` can hand one complete three-file
level/rules/clocks checkpoint, even when other already admitted
saved-data and UUID-primary checkpoints live in the same saver.
The previous timed metadata planner admitted only an isolated pair
of level and one bank. It refused this actual complete file source
before physical replay.

One scoped exact file-family owner now accepts the real level-first
clock/rule triple, with identical record/batch tick for each grouped
row, in a complete single ordinary timed hash-named saver. The
cohort may also include the already typed ordinary minecraft
command-storage, scheduled events, random sequences, stopwatches,
and at most 64 existing canonical UUID primaries. All selected
current files must be present regular unshared files. Both actual
paired metadata banks and every independent selected key must have
strictly ordered earlier/latest journal bodies. The actual current
level must be the strictly later exact latest journal body, with
its actual previous level backup the exact preceding journal body
and identical immutable world metadata. No other paired batch,
solo level, missing primary, time-only name, foreign/unknown raw,
other saved-data/plugin/progress family, spatial record, oversized
source, provider, additional saver or arbitrary mixed metadata
combination joins this scope. Old isolated pair and mixed
level/UUID backup sidecars and their admission stay separate.
All existing typed validators, including the read-only/authority
game-rule fields and ordinary feature set, remain.

Current files are selected by native strict marker mtime. A pending
current primary must have exactly its strictly earlier journal raw
body, distinct from the intended latest. A retained current primary
must have exactly the intended latest raw body. The persisted
`complete-files` sorted/checksummed sidecar binds all nine physical
primary source names (or their bounded admitted cohort subset), their
raw digest and original precise FileTime, the actual preceding
level backup's precise time/raw digest, initial ordered older set,
exact attempt marker and original journal. No name or disposition
is guessed from a partially applied current file. The former UUID
row provenance/forced publication machinery is shared by this
current-only cohort; no backup is a replacement target. Active
source parent file identities, original current/accepted staged
inodes, precise input times, content, provider pin and mark are
rechecked across every ordered callback and physical publication.
A later source that is readable after a failed sync is freshly
staged, forced, atomically reissued and directory-synced in the
same first-key native source order, even when raw bytes are matched.
Java retains the captured precise initial time on a retained
file's forced staged replacement so a restart keeps its exact
stronger source witness; the native reissue stamps a new file time.
The actual primary needs a writable open, not just a writable
directory, and the ordinary access mode is preserved. Already
published readable intended files require the original exact
before-image and are reissued before retirement. Backups and all
unrelated files remain untouched; private copies keep only the
witnessed selected source and previous-level instants. An observed
late failure can leave earlier accepted exact files in a marked
Java attempt, never an improvised destructive rollback or unknown
overwrite, and the original complete journal is retained until
cold continuation. Native can roll back after a writable-open
refusal; final restored bytes are compared, not claimed as the
same failure-handling implementation.

Actual JDK21 Linux fixture opens one SavedWorldStart, calls the actual
stock grouped clock/rule saver and independent command, timer queue,
named RNG, stopwatch and PlayerSaveFiles capture/prepare/publish
checkpoint callbacks under its existing lease. No hand-constructed
source journal records. Two real snapshots compose fourteen complete
batches and eighteen exact source bodies across nine current targets
(in order: level, rules, clocks, command, schedule, RNG, stopwatch,
two UUID primaries). Three physical cases exercise mixed, all
pending except level, and all retained; private copies and real
exclusive cold level/clock/rule/command/schedule/RNG/stopwatch/player
readers, before-images, new physical primary inodes, untouched
previous level and UUID backup raw/time/inode, terrain/settings
and unowned weather absence are checked. Four killed JVMs stop at
marker, after banks/level, after first UUID, and after moving the
journal. The real protected command primary and retained RNG
primary refuse writable open, keep the exact journal/backup,
and recover after their original mode is restored. Thirteen
integrity controls refuse absent/wrong or wrong-time sources,
source/backup drift, missing/foreign archives, altered already
published primary, duplicate ticks, split/wrong tick metadata and
unsupported source key. Three actual same-content inode changes
(previous level backup, parent directory, accepted primary after
publication) refuse before later files/retirement.

Independent pinned Calx 0a957126 / verified ff3db0fa comparator
`java/tools/reference/rescue_complete_file_cohort.calx` consumes
the actual Java source bodies, produces its own complete physical
`Journal.open/add/close` with identical order and ticks, and runs
actual native `recover` through all three selection shapes plus
real pending and retained protected-primary refusals and retries.
Forty-five per-key native dispositions: 23 differing replacements,
22 retained reissued. Every native current primary's post-write
mtime independently verifies fresh physical reissue; the three
previous files have unchanged exact raw/times. Native emitted a
5,511-byte journal SHA-256
`9dc9e4aa7010971ec78dc42779923ee05b412104da18dd01fe39c470b660e540`.
Java recovered that independently emitted journal using the actual
nine physical source files through three private/cold cases, four
halted JVMs, and both genuine protected-primary refusal/restarts.
All fourteen batches/eighteen record ticks, source order and
prior/latest bodies match. Evidence:
`evidence/native-complete-file-cohort.tsv` SHA-256
`7267c1dbf8ef2cf7c21e9acf53f5144152bae573f196996faa8776e17b691585`.

Reproduce: run `RescueTimedCompleteFileCohortTest --export <new-dir>`,
run the freshly built native comparator with that directory, then
`RescueTimedCompleteFileCohortTest --native <same-dir>`. The ordinary
default test uses the real stock Java saver directly. This closes
one coherent ordinary current-file history including all selected
typed source owners at that physical cut; still no general native
#1751/#1795 parity, time-only recovery, arbitrary mixed metadata,
native provider/storage plugin recovery or official-client claim.
