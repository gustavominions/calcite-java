# ordinary unchanged-region failure and already handed player saves

Native CAL-2892 keeps independent player file work separate from an
unavailable store. This local ordinary Anvil prerequisite deliberately does
not claim that the native provider-ended lifecycle exists in Java.

When an actual unjournaled stock ordinary clock/inhabited-only existing
inline terrain write fails after publication begins, the ordinary world
remains fenced. If independent immutable verified player work had already
been handed to the normal serialized owner, the terrain writer can retain
a bounded (up to 4 MiB) exact before-image proof. It records the complete
regular physical MCA's identity, length and SHA-256, including its header
and free sectors, before attempting the write. The whole file must still
match at failure and again for any previously accepted player family.
Missing or changed identity, length, bytes, unreadable source, unknown
ownership, block/lighting/queue changes, sidecar transfer and larger files
do not grant this exception. No extra proof read is performed without
already handed ordinary player work.

A matching receipt allows only that older verified player's immutable
independent NBT/statistics/advancement family through the existing
per-UUID target preflight and writer. A subsequent player family cannot
use the receipt, and neither can new reservation, unrelated world
actions, coupled player/terrain edits, arbitrary direct saves, or a changed
failure fence. The earlier journal-before-terrain drain rule is unchanged.
No failed terrain write is acknowledged, repaired, or marked durable by
this route. Cold opening still uses the ordinary physical files.

The Linux optional modes in `OrdinarySavePreflightIsolationTest` exercise
two actual kernel file-size failures (single-slot and grouped writes),
not a mock throwing an exception in the save routine. The 73,728-byte MCA
remains exactly unchanged; the healthy previously handed player's three
files save, the separately invalid earlier player and the post-fence
family refuse, and the ordinary terrain/admission fence persists. A
third case changes one physical header timestamp byte after that same
failure and refuses the older healthy player too, notwithstanding readable
chunk bodies. A fresh cold lease validates the complete original or
successfully published files. The previous journaled failure regression
also remains green.

To repeat, run the class with `--local-seed DISPOSABLE_WORLD` in an empty
parent and use its printed length as both soft and hard RLIMIT_FSIZE in a
new JVM with SIGXFSZ ignored. Use `--local-group`, `--local-single` or
`--local-changed` with its own fresh world for each case. The native
companion `tools/reference/ordinary_local_failed_player_drain.calx`
takes a successful Java group fixture and uses the actual native ordinary
region writer and independent native Saving player file owner under the
same size cap. It is not a synthetic storage-provider substitute.

Pinned native companion executed: actual native RegionStorage under the
same 73,728-byte kernel file-size cap returned system error 27 (EFBIG)
and retained the complete MCA bytes. Its independent Saving owner
completed all three file-family receipts. Player NBT is logically equal
(the two root key orders are different, so raw equality is not
claimed); previous player backup, statistics and advancement bytes are
exactly equal. A separate Java ordinary body-change control retained the
physical original but still refused player drain, because the requested
change was not metadata-only.
