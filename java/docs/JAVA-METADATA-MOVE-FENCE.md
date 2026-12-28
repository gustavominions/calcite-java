# CAL-3142 — metadata publication preserves old and new images on directory-sync failure

Native source `ellipog/calcite@5e31929d0fad651158ca993a9cdd2dafe396c388` (#1764), `src/storage/world.calx` safe_replace and `src/test/world_folder.calx`. Java base `05356a51`.

Native formerly retried a compound move+parent-sync: a move might succeed, parent sync fail, retry delete the only backup, then fail to move its absent source. It now resumes the already-moved phase. The Java copy-before-replace owner never removes the only primary, but LevelDatFile's bootstrap save failed to fence its parent at all; player and clock metadata fenced only once. A failed parent sync must stay distinguishable from a failed atomic move.

Changes: shared MetadataPublication retries only the directory sync for a published regular file up to ten times, verifying its file identity (where available), size and modified time; never performs the rename or deletes either image. LevelDatFile now uses it after both backup and primary rename. PlayerSaveFiles ordinary and checkpoint save and the level.dat/level.dat_old steps of WorldTimeFiles live stock clock, local clock and spawn initialization use it. All retain existing caller leases, staged writes, source verification, journal/begin/witness rules and exceptions. Ordinary unrelated SavedFiles (weather, clocks, maps etc.) retain existing sync semantics.

A permanent failure during the copied backup's fence aborts before replacing the last known-good primary. This intentionally preserves Java's stronger pre-existing copy-owner safety rule rather than mirroring native's already-moved old primary after a failed fence. A permanent failure during the new primary fence is reported, but the new primary remains in place. No automatic deletion, rollback, retry of a stale checkpoint, or journal retirement is added. Windows retains the existing directory-fsync availability behavior.

Real Linux, uid 1000 POSIX test: writable/searchable directory without read access lets move succeed but prevents directory force. Old LevelDatFile incorrectly returns success and fails the new regression. Candidate checks exact old/new images in five physical level/player/checkpoint/live-clock save scenarios; verifies transient actual denied fence followed by a successful retry on the same inode; verifies ten failed fence attempts, no rotated/deleted backup, no dangling staged files, and fresh/fenced owner reopens. Ten standalone suites pass: MetadataMoveFenceTest, LevelDatFileTest, PlayerSaveFilesTest, PlayerCheckpointFilesTest, ResidentPlayerCheckpointTest, GroupedSavedDataFenceTest, StockGzipRootPersistenceTest, PreparedLocalSavedWorldTimeTest, DynamicAnvilRescueTest, WorldSavedDataDurabilityTest.

No power-cut proof, no changes to native recovery implementation or current perf branch, no publication.

## Exact CAL-3142 stock metadata replacement delta

The preceding copy-first implementation stopped on a permanently refused
backup directory fence, leaving two copies of the old primary. The native
regression under a writable/searchable but unreadable directory instead
requires the new primary and its previous image to remain after both moves,
while the operation reports failure. The ordinary paired stock replacement
now matches that source behavior while retaining the copy-first staging:
the forced backup's digest must be the exact primary before-image. Distinct
staged/target names share the same captured real directory; each actual
atomic move and its resulting regular file identity and SHA-256 are checked.

A proved `AccessDeniedException` from the backup's actual parent fence
defers only that fence and only when the directory identity is known.
The exact primary, moved backup, incoming staged image and parent are
rechecked before the second move. Unknown I/O, replaced directory, changed
image, refused move or absent source fail closed. After the new primary
moves, the same parent is forced up to ten times with both exact published
identities and contents rechecked. No move, deletion or backup rotation is
reissued. Only a successful final force permits both publication witnesses;
if the backup force had succeeded, its ordinary earlier witness is
unchanged. No healthy receipt, later grouped files or journal retirement
can follow a failed final fence. Existing single-file and recovery-only
archive paths retain their prior independent sync semantics.

This is wired into actual level.dat bootstrap, first-level refresh,
spawn initialization, local and stock grouped time saves, and ordinary
and immutable checkpoint player primary/backup writes. The test uses
real POSIX access refusal, not an injected success, for permanent
directory denial and release before the final force. Four successive
real level saves and two player/checkpoint save generations preserve
the exact new/previous pair on failure. The transient physical fence
succeeds without reissuing either move; staged inode identities survive.
A permanent paired refusal performs one backup attempt and ten final
attempts with no witness; exact same-size/time backup mutation and
unknown fence errors cannot authorize the continuation. Actual local
world clock save with an owned rescue journal retains exact new level
and old backup, leaves the subsequent clock unchanged, refuses
checkpoint/healthy close, and cold recovery restores both actual
journal records after rewinding the physical primary. No power-cut
proof, guest API, or unrelated storage-provider change is claimed.
