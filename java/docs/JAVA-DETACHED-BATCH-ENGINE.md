# Pure detached batch engine extraction

The tested rank-prefix/anchor-owned mutation reuse engine now compiles
with the main generation package, not the tools package. This is a
source move and narrow owner capability, not a production scheduling
change. Exactly three classes moved:

- `FreshUnstructuredBatch` (rank, prefix, ownership and anchor reuse);
- `OverworldBatchHistories` (per-lane exact resolver transitions);
- `AnchorTerrainWitness` (immutable pre-decoration fields and leaves).

They remain package-private. No duplicate tool implementation is
retained. Their generation/replay/lighting methods are unchanged;
the only engine addition is the shared bounded center-geometry gate.
The previous experimental modes and smoke-test factories remain
package-private for benchmark regression callers.

The new pure public boundary is:

```java
Optional<StockWorldGeneration.DetachedFreshBatch> engine =
        owner.beginFreshBatch(orderedCenters);

// Only a future caller with approved same-snapshot inputs may use this.
engine.orElseThrow().generate(ownerTickCodec, perCenterGameTimes,
                             detachedResultConsumer);
```

`beginFreshBatch` rejects incompatible stock generator settings via
the existing exact owner capability. It accepts 2..25 distinct centers
in a 5x5 cluster and validates every required terrain closure against
the world boundary. The returned one-worker capability uses the
owner's actual source, verified assets/template/facts, seed, shape and
skylight. Each invocation must supply all per-center game times and
the matching owner's tick codec. Once started, a batch is single-use.
Outputs are detached `FreshStockLighting.Generated` values, not
durability receipts or ready live holders. No file-region storage,
ticket, executor, admission, packet send or runtime scheduling
interface was added to the engine.

The detached tools adapter now consumes this public pure capability
rather than extracting and rebuilding the generation inputs itself.
Its atomic-capture provider and strict publication outcomes remain a
separate dependency. The ordinary `StockWorldGeneration.begin` and
`TicketedStockChunks` paths are unchanged; no live caller of the new
capability exists. Actual atomic read-set capture and any separately
validated sealed publication capability still require strictly bound
storage/permit/input ownership and a legal scheduler observation order.
Cooperative job-boundary withdrawal and owner installation/lighting
remain runtime integration steps. In particular, the pure API does
not authorize bypassing strict per-lane invalidation.

## Extraction checks at 9447585

Full exact main build: 959 Java sources (956 existing, three relocated)
compiled with no tool sources or tool classpath. The seven existing
rank-prefix, worker-scaling, history/anchor and detached adapter tool
callers compiled against those main classes. No duplicate class
definitions remain.

The new main-classpath-only `StockDetachedFreshBatchTest` verifies
2/2 full-height stock Overworld raw packets, terrain NBT documents,
entity and POI sidecars and scheduled tick queues against independent
ordinary owner generation. It also rejects singleton/duplicate/scattered
or border-crossing centers, missing templates, structure-enabled
settings, missing times and reuse of a completed capability. It uses
verified optional asset exports and skips when the inputs are absent.

The relocated rank-prefix benchmark on seed 42, x=-3..1/z=-1..3,
full height -64..319, using the anchor-reuse policy matched all 25 raw
outputs against ordinary independent cohorts. It retained the same
400 history variants, 225 anchor terrain hits, 94 reused anchor passes,
96 additional passes and 276 peak mutable bodies as the previous
benchmark-only implementation. The older timing receipts remain
historical; no new speedup or live TPS claim follows merely from moving
these classes.

The constructed climate fallback fixture also matched all 50 raw outputs
(25 normal plus 25 reversed request order), including actual 10/25 and
15/25 independent fallback lanes, respectively. The relocated strict
adapter fixture matched another 2/2 full-height raw owner outputs and
kept its fake strict publication outcomes (one READY and one
ORDINARY_REQUERY). These tests verify the new interface/extraction,
not a live Anvil group transaction.
