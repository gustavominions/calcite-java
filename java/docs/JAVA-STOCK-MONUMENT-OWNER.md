# whole stock ocean monument placement

In Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0, the detached
worldgen.monument_pieces.monument_piece reconstructs the whole monument
graph from the start's world seed and chunk. Each intersecting chunk receives
its building, walls, rooms, waterways, footings and one of the three elder
encounters where applicable. The elders use spawn_mob_from, which in the
normal detached region delegates to spawn_mob and WorldgenMobs.spawn_from.
Its fresh persistent resident finalizes with the real region's random.

The previous Java elder used a separate synthetic positional finalization
stream, incorrectly storing every default attribute and a negative Fire
value, and leaving the region's random unadvanced. The actual fresh native
elder stores the instantiated follow-range attribute and normal fresh body,
80 health and the placed UUID. MonumentPlacement now uses this exact
fresh detached owner. The existing mansion fresh-resident code shares the
native Mob.finalizeSpawn prefix (two double draws for the triangle and a
handedness float); species-specific fields/draws remain distinct.

## reference

java/tools/native_stock_monument_owner.calx invokes the actual complete
monument_piece, four ordinary world seeds/start chunks whose generated
orientations cover all four directions. It visits every one of the 16
intersecting chunks in each start, with actual underwater floor, water
and ice/packed ice/blue ice controls. The old owner diverges on its first
elder in seed 1 chunk (-2,-1) in body fields and the region RNG.

StockMonumentOwnerTest compares 64 complete decorated columns
(1,572,864 block states), all 394 scheduled tick rows, postprocessing lists,
both random tails, and all 12 native elder bodies (three per start).
Native raw 6,309,884-byte SHA-256:
3d47a2a94aa17b72e89a4949212e40d97f8f69b6e275287a37d024def5b73bfe.
Canonical transcript SHA-256:
2cd34ea8e4fdfe01c9d27ef51bfc72ecb975e64b4ff96da07813f88159757f93.
Compound keys are canonicalized for exact field values; list order is kept.

Every detached column finishes through actual stock lighting/storage,
writes the complete terrain record in an Anvil region, closes and reopens
the file, compares its whole bytes, all blocks, and decoded queues.
Each elder's physical entity sidecar is written, closed and reloaded with
full byte and row equality. The shared fresh-finalization refactor also
passes the existing 48-placement mansion golden unchanged. The test accepts
the native fixture stdout or independently checks the pinned canonical
digest with CALCITE_TEST_FEATURE_FACTS. No live elder admission or active
guardian simulation, keyed profile, custom registry, or new world authority
is claimed.
