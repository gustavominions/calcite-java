# native timed missing-player-primary recovery

CAL-3121 (#1751), native 0a957126, D2654 and
`src/test/cal_3121.calx::past_the_journal`. Native
written-past recovery consults the ordinary previous
file when a primary is absent; a strictly newer
backup stays, while an older one does not suppress
the journal. This is distinct from the existing
ordinary current-primary recovery family.

This bounded Java slice admits one complete normal
timed player-only saver with up to 64 canonical
existing UUID paths. Every original primary must
be absent, every existing regular nonempty .dat_old
decode as the same current UUID, and every source
must have a strictly earlier real readable same-key
record. Equal/backward record-tick ambiguity is
not admitted. A backup with native modification
milliseconds > the exact timed mark must be the
exact latest durable journal body; leave primary
absent. A backup <= the mark must be the exact
immediate previous readable journal body; restore
the latest primary. Neither an unknown newer body
nor a valid-but-wrong earlier body constitutes proof.
The existing current level must match the exact
source header and current metadata, and the global
stock storage pin must be absent. No fallback level,
mixed original present/missing primary set, other
file or region family, all mark, additional saver,
missing/unknown backup, new UUID, player admission,
authentication, rejoin or authority extension.

The native attempt's sorted retained source keys
and existing marker remain unchanged in format.
The separately checksummed backup-players witness
records each precise original FileTime epoch seconds
and nanos plus raw backup bytes (same composite
SHA encoding as the other read-only observations).
The old primary witness formats remain byte-identical
when this specific family is absent. On restart the
initial missing primary is either still absent or
exact intended journal bytes with the exact original
backup already observed in the attempt. Retained
primaries must stay absent. A persisted backup cannot
be reclassified by a new timestamp, modified raw
body, or a current unknown/restored prior body.
Backup/level/mark/pin and all pending/retained/
published primary states are rechecked after each
before-image callback, before publication and through
the final durable archive. The fixture proves source
archive cuts, not a power-loss simulation.

The before-image callback observes the actual raw
backup itself, not a nonexistent primary. A retained
backup is never renamed, rewritten, forced or
retimestamped. Older/equal backup also never changes.
A differing absent primary alone is staged in its
actual same directory, forced, published with no
replacement requested, exact file identity checked,
and the directory fenced. A resumed exact already
published primary is reissued before journal retirement
to preserve the ordinary failed-writeback fence. The
archive may reconstruct an unmade observed copy only
from unchanged exact backup; if a primary is already
restored the observed original copy is mandatory.
An unexpected archived primary is refused. Private
recovery preserves only the specific verified backup
instants in its own copy, with no source modification.

Physical JDK21 fixture uses three existing UUIDs and
actual PlayerSaveFiles.captureCheckpoint,
prepareCheckpoint, publishCheckpoint and production
StockWorldRescue.playerCheckpoint callback in one
exclusive offline saver, with no player connection.
Six actual complete durable source frames, two real
physical checkpoint bodies per UUID. The native
half-replace fixture removes the primary name,
leaving either exact earlier physical backup or the
actual latest primary moved to its old name. Earlier,
equal and strictly later times, two restored primaries,
one retained-only backup; all-later and all-older
variants also pass. Actual private copy and cold
PlayerSaveFiles readOnly.load choose CURRENT or
PREVIOUS appropriately; every backup raw byte,
FileTime, in-place file identity and unrelated level/
backup/neighbor/player/terrain remain exact.
Complete real source journal and original observed
backups archived, no nonexistent-primary archive.

Five actual halted JVMs: marked, first physical primary
before second, all primary/observed publications,
moved original journal, and a restored primary whose
name disappeared again before recovery resumes.
Baseline refuses the actual missing current primary.
Twenty-six strict integrity controls cover unknown/
missing/wrong-UUID/incorrect older/newer bodies,
mixed present/missing or target source, duplicate/
backward tick ambiguity, unknown/missing level,
pin/all mark, current unknown or already retained
primary, changed/lost observed copy, unexpected kept
primary, missing/changed witness, exact sub-ms
timestamp drift, native mark drift, and callback
cross-primary/time changes.

This is the known current stock UUID-only portion of
native CAL-3121 written-past. A separate subsequent
known mixed level/UUID missing backup slice is documented
in JAVA-NATIVE-TIMED-KNOWN-LEVEL-PLAYER-BACKUPS.md.
The literal arbitrary mixed native fixture,
time-and-size-only identity, unknown newer backups,
and providers remain partial.
