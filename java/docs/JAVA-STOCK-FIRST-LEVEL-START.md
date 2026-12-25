# ordinary reopened stock first level save

Native CAL-3152 (#1807), D2670 save_first / FirstLevel / write_after,
moves the version-current reopened level.dat write onto the saver before
any later world publication. Initial new, migrated and provider-owned
levels have a different synchronous start; hot process adoption writes no
new level.

The actual ordinary cold OnlineServer path now opts into an explicit
reopened-stock startup. The exclusive lease first reconciles any prior
ordinary rescue journal but does not open the new writer. It loads the
current initialized level and captures its immutable before-images and
canonical replacement (including unknown named-root/data fields). The
first task of the existing cohort storage lane stages, forces and publishes
the exact former primary as level.dat_old, then publishes the new primary
and checks both images. The refreshed in-memory metadata agrees with the
actual saved file, including version history. The new journal names the
exact level hash independently verified after the first write.

Read-only startup may proceed while the first task is outstanding.
Every existing stock write/admission owner reaches the first-level barrier
before its own file operations. The first writer needs no world I/O
monitor to complete, even while another owner is waiting under that
monitor. A clean pre-publication I/O refusal can continue on the exact old
primary and backup, with its actual old identity in the new journal; any
source drift, uncertain partial publication or failed new header instead
refuses live writes. Queue rejection leaves an unspent handoff; an
unsubmitted startup leaves its previous level intact. Stop / failed
later startup waits for an accepted task before releasing session.lock,
including interruption of the waiter.

StockFirstLevelStartupTest drives this actual owner with a held first
storage task, a waiting ordinary command-storage publication and rejected
early admission. It compares primary/backup bytes with the existing
canonical LevelDatFile writer, verifies version/unknown fields and the
new journal identity, then reopens and replays the real record before
the next first task. It also exercises rejected submission, actual POSIX
pre-publication directory refusal and subsequent healthy save, a stale
captured backup, interrupted close waiting and lease retention, unsubmitted
and uninitialized starts, and historical current-layout migration.
OnlineFirstLevelStartupTest exercises the real cohort service and stock
factory with the new explicit startup route before worldOpened.

The ordinary new-world/private creation, old-version migration, recording,
plugin/provider, and supervised process routes remain separately gated
and are not advertised as native complete initial-save parity. The stock
first writer's failure fallback is intentionally stricter than native for
ambiguous or partial writes. The Java owner still waits at some read
boundaries which native can overlap, and does not claim that Done always
precedes the disk write or any measured startup speedup.
