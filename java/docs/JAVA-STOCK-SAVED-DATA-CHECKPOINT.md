# ordinary saved-data checkpoint handoff

The stock periodic owner hands the immutable scheduled_events,
random_sequences, and stopwatches snapshots together to the existing serial
storage lane when the ordinary no-peer/no-rescue gate admits it. The existing
entity checkpoint gets priority when it has work; the two receipt types do not
overlap. This covers the native Save.Data writer's three ancillary file
families, not the general terrain, plugin, replay or rescue saver.

The live tick owner takes exactly the dirty generation at handoff. New
scheduled entries, random draws, and stopwatch changes continue to accrue
while physical writes are outstanding. The worker uses the existing exact
before-image comparison, bounded encoding, forced temporary and durable
replacement. It never reads or clears mutable live state. The live owner
alone accepts each completed physical source and restores dirty flags for
unaccepted files. A stale middle source preserves the as-yet-unwritten
suffix, and an ambiguous write fences its existing part of the world owner.
A definitive accepted file family is needed before dependent metadata can
publish, even if the worker has physically completed. Explicit checkpoint,
stop, and lease closure preserve the original barriers.

`OnlineStockSavedDataCheckpointTest` uses the ordinary actual periodic
OnlineWorldFactory path, a real storage worker, and complete saved files.
Two later real world ticks execute with the worker held, preserving the
earlier and younger live cuts, primary/backup level metadata and cold data.
The stale middle-file test modifies a physical source after handoff; only
the accepted prefix retires and the exact-source restored suffix retries.
The `tools/reference/stock_saved_data_checkpoint.calx` companion passes the
same captures to the pinned native `Saving` Save.Data writer. All six
complete uncompressed saved-data images (841 bytes) match Java byte for
byte. This is an owner-level nonblocking proof, not a whole-world TPS or
native parallel saver claim.
