# stock poi region checkpoints

The ordinary stock saved-world checkpoint writes a contiguous run of two or
more dirty POI records sharing the same existing Anvil region as one durable
body/header batch. It does not sort the dirty queue or retire a row before
the physical region close finishes. Current canonical source bytes must
still match on disk. A stale row is left to the existing scalar path after any
preceding checked prefix is published. A post-publication failure fences the
owner as an uncertain POI write. This is not an asynchronous save worker.

Runs are capped at 32 records and 4 MiB of input plus output. The scalar path
still handles missing, external, migrated, extended and large records, direct
terrain edits and nonordinary owners. Terrain and the original unjournaled policy do not change.

Against Calx `0a957126`, `tools/reference/stock_poi_checkpoint_fixture.calx`
uses the stock POI loader, consistency scan, dirty order, native entity-I/O
POI store, sync receipt and cold MCA reads. Its output is the frozen TSV
used by `StockPoiRegionCheckpointTest`. With an optional directory argument
the fixture also reads Java's before/after MCA files. For 16 repaired chunks in
three regions all 16 source and target bodies match byte for byte (1,824 target
bytes). Actual JFR metadata forces on these three files fall from 48 to 9;
this is a checkpoint syscall count, not a throughput or server-tick estimate.
The test also checks terrain, an unrelated POI, cold reopening, and a physical
change to the fifth pending row. In the latter case four rows retire and the
unchanged queue suffix resumes after the stale source is restored.

On Linux the optional fault modes allow a real kernel file-size limit:
seed a **fresh disposable** world with `--seed-fault DIR`, use the printed
MCA size as both soft and hard RLIMIT_FSIZE for a new JVM running
`--capped DIR` (ignore SIGXFSZ in that child), then run `--cold-retry DIR`
without the limit. This checks a failed first body write, sticky POI fence,
original file bytes and exact cold recovery, not arbitrary crash points.


## journaled ordinary ready-region barrier

CAL-2864 (#1779), D2665, and native ordinary
`Level.save_pois` / `Save.Poi` at 0a957126:
`EntityIoState.journal_pending_with` appends ordered
spatial Deflate NBT intents for a ready cut before
its first physical region write. The explicit
`Ask.Sync` receipt requires all selected region
writes and syncs to have succeeded.

The existing stock journal + sync-chunk-writes=false
policy now also permits the **validated canonical POI
repair** source prefix already present in the ordinary
stock dirty queue. The actual SavedWorldStart owner
must have opened that stock dimension; no provider,
new registration, foreign directory, overlapping
periodic cut or portal reader can select this path.
It keeps exact canonical current before-images,
existing inline slots with no external/orphan names,
unique physical regular-file identities with a single
link, and held directory identities as in the existing
ordinary periodic owner. Unsupported filesystems
without those identity witnesses keep the previous
strict synchronous path.

A ready prefix is bounded to 128 rows / 16 MiB and
16 existing region descriptors, at most 32 rows /
4 MiB in each contiguous region; repeated region runs
or unsupported/stale source rows end the prefix without
reordering. Both the ordinary no-rescue durable batch
and the previous scalar paths remain unchanged. In
particular, this does not authorize writing arbitrary
POI data, unknown extensions, migrated/damaged/external
records, or any new name under the journaled cut.

The actual StockWorldRescue owner receives one ordered
frame of the captured spatial (key, tick, exact packed
body) rows before publication. The scoped Java writer
requires an explicit complete append receipt even if
a previous checksum matches; it does not infer exact
durability from native-style checksum dedup alone.
The same held descriptors are rechecked, written,
explicitly forced and closed in dirty-region order;
physical names/parents are verified before and after
the fences and close. A failed append fences the
owner and preserves any already committed source;
a later write, force or close failure retains the
complete appended cut. No successful prefix receipt
or retirement can precede the definitive physical result. A stale later row still goes through
the existing scalar refusal after the accepted prefix.

`StockPoiJournalCheckpointTest` uses genuine stock
FULL loading and POI consistency repairs, 16 rows /
1,824 uncompressed native NBT bytes across three
signed MCAs with unchanged independent POI and terrain.
The pinned new
`java/tools/reference/stock_poi_journal_checkpoint_fixture.calx`
uses actual native PoiChunk/Pois dirty order,
`RecordStore`, `EntityIoState` with `Ask.Journal`,
`Ask.Write`, `Ask.Sync` and a physical sync observer.
One native frame has all 16 exact ordered spatial
payloads, three distinct definitive region sync
receipts and exact cold native NBT equal byte-for-byte
to the Java before/after MCAs.

Actual JDK21 JFR metadata forces for the journaled
default scalar POI path versus the selected
ready-prefix path: 48→3 (−93.75%). The existing
unjournaled ordinary batch remains 9 forces. All
16 default/coalesced Java compressed physical rows
are identical. A stale fifth row journals and accepts
exactly four earlier rows, then keeps the suffix;
the prior scalar unknown-field path stays exact and
outside the selected source. Four child JVM halted
cuts (journaled, first written, last synced, completed
receipt), an earlier physical header/body resurfaced
at the first written cut, and a real closed-channel
force failure all recover exact cold POI rows. Failed
force leaves later regions unchanged and refuses
checkpoint retirement; a successfully drained cut
retires its old source journal. This is a scoped
physical ordering and force-count result, not a TPS,
throughput, power-loss or whole #1779 parity claim.
