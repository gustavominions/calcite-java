# ordinary POI periodic receipt

Native `Level.save_pois` takes the dirty chunks in their change order
(`PoiManager.tick` / `flushAll`) and hands them to its physical POI I/O
owner. `flush_pois` is the related one-column owner. Java's existing stock
periodic path used the synchronous durable region pass even for already
held ordinary canonical POI repairs. The POI-only periodic lane now hands
the exact bounded dirty cut to the storage worker after the existing
terrain/entity/ticket checkpoint. It does not overlap an earlier
ancillary/entity receipt or admit a peer, rescue, provider, replay,
managed world, external slot, new POI file or unsupported source.

The cut holds the exact exclusive existing physical MCA and directory
identities, at most 128 rows / 16 MiB, with the existing dirty order and
contiguous same-region batches of at most 32 rows / 4 MiB. The worker
never enters the world monitor and never modifies live pending state.
No repair of invalid allocation headers or creation of missing names is
allowed. After an actual body/header/close and identity fence, the worker
records the accepted prefix. A stale following row retains its exact
suffix; ambiguous writes fence the existing POI owner immediately.

All existing stock physical accesses to an overlapping POI region await
that region's definite earlier result, before the world monitor where
possible and rechecking at the actual owner. Independent region accesses
may continue. The existing portal search registers its reader before the
handoff boundary and only waits for intersecting regions of an already
held cut; an active portal search prevents a new cut. No portal authority
is added. A newer direct edit of a durably repaired row uses the actual
new physical image, not the earlier stale pre-repair image. The tick
owner alone retires accepted plans, preserving any newer plan. Metadata
and its backup still require the live receipt; explicit checkpoint and
close drain. All unsupported/unowned cases retain the synchronous route.

`OnlineStockPoiCheckpointTest` exercises the actual no-peer periodic
OnlineWorldFactory path with the existing pinned native
`stock_poi_checkpoint_fixture.calx` images: three signed MCA regions,
16 exact physical repaired bodies (1,824 native bytes), two later world
ticks, overlapping real storage and portal readers, and an actual
same-region younger terrain/POI edit after the earlier physical write
but before the live receipt. The final 16 cold loads have no stale repair.
A stale fifth slot preserves exactly the four accepted prefix rows and
leaves its suffix untouched. Actual corrupted allocation-header bytes are
refused unchanged, and exact source restoration retries safely.

Linux fault control: with the same test class, seed a **fresh disposable**
directory via `--seed-fault DIR`. Start a child with `--fault-worker DIR`
and ignore SIGXFSZ in that child. After its `POI_CAP_READY PID SIZE` line,
set only that child's soft and hard RLIMIT_FSIZE to SIZE and send a
newline on its stdin. This places a real kernel cap after actual periodic
handoff (not during server startup). The first body write receives EFBIG
at the real 36,864-byte MCA ceiling; its old entire MCA and metadata stay
exact. Before live collection subsequent storage reads already see the
POI fence, and after collection writes remain refused. Run
`--cold-retry DIR` in a fresh uncapped JVM: all 16 native bodies are exact.
The existing synchronous group test also passes (9 physical forces,
accepted-four/stale-fifth and cold retry). No whole-server TPS claim.
