# native timed written-past: wholly oversized-only read-only saver

CAL-3247 / CAL-3267 (#1838), native 0a957126. This is a
distinct narrow read-only source history, not an expanded
terrain replacement. One complete single ordinary timed saver
contains only inflated-quota terrain records, at canonical
Overworld/Nether/End region paths. No readable fallback record
or ordinary saved target appears anywhere in that saver.
Each record is valid inline compressed framing under the
existing quota predicate. Every target's current ordinary
region and current inline body already exist and decode as
current typed position, DataVersion and LastUpdate. External
streams, even an orphan target sidecar, missing/invalid
current records, unknown/custom folders, multiple savers,
mixed readable/file records and -all marks remain refused.
The world must have its existing current exact journal-known
level; no damaged/missing-primary fallback or migration.
A separately proven terrain-only mixed source now allows
read-only no-fallback keys beside newest oversized readable
prior keys, never inserts the former into the replacement list,
and checks them across shared-region publication.

Native `storage/rescue.calx::older_than_world` for
`untouched` oversized-only keys compares the current readable
slot's signed i32 header timestamp to the timed mark second
(>=). If later/equal, there is no missing newest data notice;
if earlier or signed-negative, current bytes are left as
saved and the unreadable newest is reported/retained.
Without a readable journal fallback, LastUpdate cannot
select a replacement. The native `latest` order and `older`
selection are empty in this source slice. The suppressed
subset is separately persisted and includes explicit empty
and all-suppressed cases; no slot is created, replaced,
rewritten, reissued or forced by the recovery.

A distinct sorted readonly-terrain SHA section binds each
initial signed header time (four big-endian bytes) followed
by the original exact raw inline record, so even a changed
header in the same suppression class refuses. The existing
oversized-newer checksum binds the original suppressed
subset. Earlier timed witness formats are byte-identical
when this absent family is not present. On resume there is
no intended replacement alternative: the current header and
raw body must match exactly. The observed whole MCA copied
into the archive is read-only evidence, never a replacement
region or a participant in world durability rewrites; both
its target slot/header digest and current digest are verified
before moving the original journal. If the observed copy was
lost before archive, it may be reconstructed only from the
exact witnessed unchanged current slot; a different copy
refuses. Global/dimension pins, current level identity and
exact raw slot/header are checked again after archive-copy
callbacks and through retirement. The original full
oversized-only journal always moves into the attempt before
archive, including when the native suppression subset
covers all records (conservative preservation).

Physical JDK21 fixture has four genuine >32MiB valid stock
NBT region records compressed inline and no readable
journal fallback, two ordinary physical MCA files, equal,
later, earlier and signed-negative header times, deliberately
opposite LastUpdate values. Mixed, none and all-suppressed
cases exercise private copy and actual cold recovery. Exact
whole world MCA bytes, in-place last-modified timestamps
and file identities are unchanged, plus original level,
backup and unrelated neighbor. The observed whole archive
copies and all four initial composite SHA rows are exact.
Five actual stopped child processes cover marked-only,
one observed MCA copied, all copied, original journal moved
before archive, and a lost observed copy reconstructed
from the unchanged exact current body. Twenty-nine controls
cover missing/invalid/external stock terrain and orphan sidecar,
other paths/savers/mixed/-all, missing/damaged/different level,
provider pin, changed raw body or even same-class timestamp,
damaged kept body/header, forged suppression/corrupt witness,
changed journal, and raw/header/level/pin drift in the final
archive-copy callback. Source-derived physical Java evidence
only, no native runtime or power-loss proof and no broadened
generic recovery, replacement or player/provider authority.
