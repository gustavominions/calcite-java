# worker spawn-origin loan (CAL-2993)

Reference: Calx `cea38fb5f` (#1654), `server/level.calx` `TerrainColumns.known_conductor`
and `world/natural.calx` `spawn_category_for_chunk`; `random/taped.calx` uses the legacy
48-bit source for `next_xz_16` and the bounded Y draw.

A region that qualifies under D2616 may capture up to 512 of its FULL, entity-ticking
columns. Every column must be owned by that region. `WorldChunk.SpawnTerrain` copies
256 WORLD_SURFACE heights into shorts and two 64-cell masks per section, 896 bytes of
primitive arrays for a standard 24-section Overworld column (excluding object headers).
Workers see immutable data only; no live palette, level handle, block-entity reference,
mutable RNG, or IO. The pure origin plan produces x/z/y, a tri-state conductor hint,
and the resulting raw legacy state. The mixed/dynamic hint remains unknown.

The owner rejects a plan if its layout, loan identity, FULL receipt, entity-list receipt,
source seed, sampled surface or conductor hint changed. A FULL chunk may stop ticking
without unloading; its old plans are invalid even if it is relisted. A rejected plan
consumes no RNG; accepted plans consume the exact draws on the existing RNG, preserving
its Gaussian cache and any subsequent pack-walk draws. The owner still rechecks the
live origin and handles all mob rules, plugins, pack draws, IDs, and entity admission.

The normal Java owner path is unchanged, apart from factoring the same continuation.
This is the bounded origin-read/owner-admission seam, not a full regional spawner or
performance claim. `SpawnOriginLoanTest` dispatches immutable plans to four workers
against actual ticketed terrain and compares actual spawn continuation to the serial
owner, including canonical saves, local caps and next RNG. Production batch planning,
regional RNG lifecycle/recording, worker biome/light/collision loans and conflict-aware
commit (and random ticks/weather) still need the architecture in `JAVA-REGIONAL-WORK.md`.
