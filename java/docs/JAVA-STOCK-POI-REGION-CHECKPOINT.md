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
terrain edits and nonordinary owners. Terrain and journal policy do not change.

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
