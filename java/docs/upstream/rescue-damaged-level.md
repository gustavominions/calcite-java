# CAL-3121: damaged primary metadata and a pending journal replacement

Native source 0a957126: `src/storage/rescue.calx`, `check_level`, and
`src/test/cal_3121.calx`, `damaged`. The latter's unchanged four-case
body was compiled and run in isolation (unused native test functions and
imports removed and main restricted to `damaged`). Pinned compiler
ff3db0faa923; original source SHA-256
`227618a1c2f7fe477d6c71f0d41d9db830051359543c3054ee953d445f80b1fd`;
targeted source SHA-256
`90d63c83fa3a253d72bf5864c39220acc1e214a82d2b441b5fa4292c2d474ccf`;
witness executable SHA-256
`cfc80bdf8ac3496e66b8ab7ae068d38c319cb2dd7cbae2c8696ae36bdb88aea3`.
Native output: `native CAL-3121 damaged() 4 physical cases ok`.

Java `RescueLevelReplacementCutTest` now verifies a real truncated
compressed primary, a valid exact-known `level.dat_old`, and a pending
current journal replacement: direct startup, marked attempt startup,
private copy (unchanged source), raw damaged primary archived under
`replaced/`, exact journal/terrain before-images, valid backup retained,
untouched neighboring chunk and second cold reopen. An actual denied
POSIX read leaves the world and journal untouched, and a subsequent
readable start recovers. Wrong/invalid backup, readable wrong root,
bounded decoder refusal and pending retirement remain conservative
refusals.

## No-pending level write and actual startup fallback

Native `storage.world.WorldFolder.load_level` reads the previous metadata
after replay has left a missing or damaged primary. The direct pinned
native witness `java/tools/stock_previous_level_fallback_reference.calx`
(source SHA-256
`71ebc3ed320e7b4264721bd3bd1fd253aa3d297713811555643e99f1862cb24a`,
executable SHA-256
`a60916e573d5993815c5a787550160219bbd0a25390a4db945d042bd27f1595f`)
confirmed both missing and damaged cases: exact previous bytes become
primary, old name is consumed, raw damaged bytes are archived.

Java now allows exact-known backup identity when a complete journal
does not contain a level write. A journal-only private copy still leaves
the primary untouched; it applies only the actual recorded targets. The
ordinary rescue-enabled startup under its exclusive lease then publishes
the verified previous metadata before opening the new journal writer.
The same fallback handles a standalone missing/damaged primary after a
cut with no active logs.

The Java metadata owner durably archives an existing damaged primary
before atomically publishing the previous bytes. It deliberately
retains the exact valid backup at `level.dat_old` (copy-first, like Java's
other metadata writers), rather than consuming that filename as native
does. This is exact primary/archive recovery, **not** raw directory
equivalence to the native move sequence. No existing corruption archive
is overwritten.

The physical tests include missing/damaged/marked no-pending startup,
journal-only private copy plus subsequent boot, no-log fallback,
existing archive preserved, an actual denied folder/next retry, the
ordinary metadata save and the existing reopened first-level saver;
exact primary/archive/backup bytes and untouched physical Anvil sibling
are checked at their respective publication cuts, then on cold reopen.
A denied read, readable incompatible data, decoder quota, invalid
previous metadata, mismatched journal identity or an ambiguous
retirement remains refused. Native time/size-only identity, generalized timed
retry and provider-specific recovery are not claimed. No storage
authorization or rejoin behavior changes.

## Bounded startup read wait (CAL-3121 `unread_at_start`)

Pinned native `src/test/cal_3121.calx` (original hash above) was
compiled with the unchanged `unread_at_start` four-case body and only
its required imports, helpers and entry point (targeted source SHA-256
`9ad095a277ac812fe5a1ba4bdd1540700e3f21d99f57cae31a62a55477277c7c`,
binary SHA-256
`cbccc7b5b752b927bca778d8b052ec9b12c5e387e69d0b9e641300b8c52ba60b`,
compiler ff3db0faa923). Native output:
`native CAL-3121 unread_at_start() 4 physical cases ok`. Both primary
and previous inputs were genuinely held, both with timed expiry and a
release after one second; the untouched journal recovers next time.

Native `check_level` returns Unread before selecting a backup or
replaying anything. `recover_with` uses 250ms pauses and 5s ordinary
patience, or 60s for a Windows sharing/lock/access-denied condition.
The Java exclusive startup owner now waits within one shared monotonic
budget for an actual NIO access denial of either level input and, on
Windows, the recognized sharing/lock equivalents. It restarts the
read-only metadata validation and fallback capture together, with the
world lease retained, before creating or changing any recovery state.
After release the existing exact hash/matching journal and metadata
checks still must succeed. A timeout preserves the original denial;
an interruption propagates with the interrupted flag restored.

The physical Java fixtures hold each real level input on POSIX and
release it while a competing startup still owns the lease (primary,
previous), retain the refusal through the bounded wait (primary,
previous), and exercise an interrupted wait and a valid-but-other
primary after release. Pending journal and terrain bytes and backup
remain intact while held; exact recovery and cold startup are checked.
The NIO reason classifier also checks Windows sharing/lock, wrong
target, missing file, generic IO and parse refusal controls. Actual
Windows held-file execution was not run here. This scoped wait does
not change file permissions, infer absence or damage from a refusal,
relax hash identity, retry an unknown IO failure, delay private-copy
preview, or rerun partially performed recovery writes. Native time/
size-only identity, generalized retry of later recovery stages and
provider-specific recovery remain outside this slice.

## Held level input during optional journal compaction (CAL-3121)

Native `unread_by_journal` continues writing when the journal cannot read
`level.dat`. It may identify a world by its metadata time and size, which
this Java owner intentionally does not accept. For the already named stock
journal, the actual format-2 writer now retains its exact known SHA-256
header and all synced batches when only the primary level read for
optional compaction is temporarily denied. No successor is created. The
same exact-active-file-key, extent, retained-record and ordinal guards
used for refused optional journal creation still apply; after the next
eligible write with a readable level, the normal exact-hash compaction
resumes. No new header is guessed and no journal is pruned on a denied
input.

The real POSIX command-storage owner wrote six changed values through
the denial (three each in two worlds), preserving every earlier byte
of each named journal and the exact current target values. One case
then compacted into its second journal; the other closed with the original
three-batch file. Both recovered the latest exact value after deleting
the target and reopening the world. The original code failed on the
first held-header write. Missing primary and an unexpected newer
journal both retain the durable pending batch, reject the target write
and fence the owner. Only recognized primary-path access/sharing denial
is eligible. Initial identity, mandatory checkpoint/metadata-base
publication, incompatible target, journal ambiguity and recovery
validation remain strict; no time/size-only identity or provider path
is added.


## Exact hash history across a native time-named successor (D2654)

A CAL-3121 saver whose actual physical level cannot be read may emit
`level-sha256=` together with `level-time=<milliseconds> <size>`.
Native `recover_with` treats either kind of nonempty name as a **new
saver boundary**, not an unnamed merge. It drops obsolete older saver
names, retaining the preceding actual pending level body's hash.
The Java frame reader had discarded the time-name line entirely, so
the planner mistook a newer time-named saver for an unnamed merge and
could authorize an obsolete backup by the earlier header hash.

The ordinary format-2 codec now retains the optional native field and
round-trips its bytes. The saver identity planner follows that boundary,
clearing the stale saver hashes while retaining the last exact pending
level body and later exact level records. It **does not** admit recovery
from time/size alone: a history lacking any exact current/previous
level body is refused even where the native timestamp and extent
match. Genuinely unnamed merges, exact named headers and independently
proved entity histories retain the old semantics. No production header
writer selects an unreadable level by time/size. No new player, provider
or target-file authority, backup deletion or guessed seed.

`tools/reference/rescue_time_named_saver_history.calx` was compiled with
native 0a95712650ed9/ff3db0faa923. The fixture first obtains exact
physical Java stock-clock level and command-storage save images. Native
`Journal.open/add/close` creates the first saver with a hash; after an
actual POSIX denied read of a later physical level, a second real saver
writes a time-and-size header. Six complete native journal files
(3,109 bytes) across three histories are retained in the Java fixture,
including a preceding known level, a later known level, and a history
with neither. Native recovery exercises 27 current/missing/damaged
primary variants: nine obsolete hashes refused, nine actual
known-record sources accepted, nine time-only identities accepted
there but deliberately refused here. The exact native journal fixture
SHA-256 is
`45bec9991de6496267ff5aa577c0ad57f834a07d6c0b8da51fbb5d0e96a1232e`;
native result stdout SHA-256
`a38edf08dfd2af613be1cc6a87d52071357e7d028e154a4c702ad6a5a3b7009c`.

`RescueTimeNamedSaverHistoryTest` consumes those exact native log
bytes, verifies header framing and actual original journal bodies
against a fresh physical Java stock save, then runs nine current,
previous-only and structurally damaged current-level cold recoveries
from exact pending or later record hashes, including two private
copies. Exact original backups retain bytes, inode and timestamp;
unrelated physical region data is unchanged, original journals and
damaged before-images are retained. Eighteen obsolete or time-only
current/previous/damaged cases refuse both private preview and ordinary
startup without changing their source files or logs. An actual halted
marked JVM after level publication but before the following command
file resumes the same exact recovery on the next startup. The original
prepatch preview incorrectly accepted an obsolete native earlier-level
hash in the history without any level record, despite its newer real
time-named header. Time/size-only identity and general provider/mixed
timed-recovery histories remain unadmitted; #1751 is still partial.
