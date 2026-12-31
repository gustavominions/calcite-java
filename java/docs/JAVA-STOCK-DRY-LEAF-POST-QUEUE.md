# dry stock leaf post-processing queue handoff

The ordinary current held FULL world can contain saved PostProcessing
leaf marks. Before the native `Level.check_ticks` unpack, the native
queue owner first registers the saved block/fluid rows, then
`post_process_lit` calls the shape owner, then unpacks saved rows. Each
dry `LeavesBlock.updateShape` scheduling request consumes the actual
level-wide `new_tick` sub-order even when the queue already contains that
kind and position. The pending saved rows remain pending until unpack
(negative sub-orders); accepted new rows remain live (positive sub-orders).
The queue packs pending rows first followed by live rows in sub-order.

The Java path previously left these marked FULL columns unchanged when
the immediate shape pass refused scheduled work. The bounded
`StockDryLeafPostMarks` and `LiveDryLeafPostQueue` owner now finishes this
existing dry leaf-only handoff at `PreparedTickChecks.beforeUnpack`,
through the actual ordinary `LiveSimulationHooks` and
`LivePlayWorld.scheduleBlockAt` owner. The original mark order and all
six native direction calls survive duplicate suppression. The complete
prospective queue pack and cleared marks pass the held physical save
comparison before changing the live scheduling stream; failed comparison
does not assign any new sub-order. The actual queue receipt is checked
after the live scheduling calls.

Scope is explicitly the existing ordinary verified vanilla Overworld
factory: current physical FULL/lit source, section range -64/24, no
retrogen, upgrade/provider/blending, block entities, or retained
structures, seven already admitted dry leaf families, known dry static
local neighbors strictly inside the held column. Mark lists are bounded
and all-leaf only. No new generation, SPAWN admission, water, foreign
geometry, mangrove, mixed shape pass, managed/replay or custom world
authority. No new scheduled block kind, random draw, placement, block
mutation or block publication. A cloned live sub-order that would
interleave with prospective orders is not guessed; the source remains
unhandled. The normal unmarked column path returns without decoding or
preparing a marked source.

## native and physical receipt

`java/tools/reference/reproduce_stock_leaf_post_queue.py` verifies
the original native source hashes and inserts unchanged
`world/post_process.calx:post_process`, the small
`world/flowing.calx:liquid_of` function and
`server/level.calx:Level.new_tick` from the pinned source into the
small local fixture. The original `worldgen/shapes.calx`,
`worldgen/facts.calx` and `world/ticks.calx` execute with the real
26.4.1 data. Unsupported reads, writes, RNG and fluid scheduling trap.
This is an original-source adapter, not a linked full native Level or
whole-world comparison. The two already-held native containers exercise
a pending duplicate, a prior live row, duplicate mark, zero-schedule
mark, distinct kind at an old saved position, and two separate
block-ready cuts.

Reproduce (from repo root, using pinned compiler d41d6e11 and official
`oracle/jars/server-26.4.1.jar`):

```sh
python3 java/tools/reference/reproduce_stock_leaf_post_queue.py . src/native_stock_leaf_post_queue.calx
calx build --release src/native_stock_leaf_post_queue.calx -o /tmp/native-stock-leaf-post-queue
/tmp/native-stock-leaf-post-queue > /tmp/stock-leaf-post-queue-native.tsv
cmp /tmp/stock-leaf-post-queue-native.tsv java/src/test/resources/calcite/runtime/stock-leaf-post-queue-native.tsv
```

The stored original-native receipt has 55 rows / 1,303 bytes, SHA-256
`42aed09ecb613dc4efd638b2dee2b392df34a747b3ea4e1a48517e57c0d8aaf6`.
Eight marks produce 33 original schedule invocations, including
the duplicates, seven total pending/live entries, six ordered
due-at-101 entries, and final global sub-order 34.

`StockLeafPostQueueOwnerTest` constructs current physical MCA files,
uses actual `SavedWorldStart` storage and `TicketedStockWorld.MultiDimension`
with ordinary simulation hooks, holds both containers under PREGEN,
then independently transitions each to existing block-ready tickets.
It compares the actual saved and live tick rows (including their exact
trigger, priority, sub-order), verifies the global counter, and runs a
detached due collector on the actual live cuts against the real native
due receipt. Marks are preserved before readiness, then cleared exactly
once; all physical leaf states and ten read-only neighboring raw FULL
documents remain unchanged. Both centers' raw documents and queue packs
match after cold reopen. A separate valid competing physical source
change is refused by the existing physical comparison, no sub-order
consumed, old marks/queue retained and newer bytes unchanged even on
close. Wet, dynamic, nonleaf and seam controls fail closed. The existing
ordinary leaf tick execution, prepared tick and dry shape regressions
remain independent of this handoff.

This is a source-port lifecycle correction, not a performance claim.
