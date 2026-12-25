# Scheduled and chunk-weather owner handoff

There is now an explicit, single-use owner receipt for the actual
`TicketedStockSimulation`; the normal `TicketedStockWorld.tickAt` uses
these separate calls before resident work, and the older simulation
`tick` / `tickAt` methods delegate in the same order.

1. `prepareTurn`: run the existing begin-tick hook, advance chunk work
   and promote holders, release departed registered containers, note and
   unpack current prepared bodies with the actual queue owner. Capture
   the same full/work cut used by the old scheduled-phase recheck.
2. `drainScheduled`: collect the level-wide bounded block work, run those
   callbacks, recheck the original registration work, then collect and
   run fluid work. Preserve fresh ticking membership at each drain, including
   callbacks that changed the level. The full cut remains owner-local and
   is cleared after the scheduled part.
3. `runBlockEntities` and `runWeather`: separate one-use parts after
   scheduled work. Each obtains current ticking columns at the moment it
   runs. Weather's precipitation and section selection are unchanged,
   including the two independent RNG streams and dynamic masks.
4. `finishTurn`: acknowledge only after all three parts were consumed.
   A frozen turn performs preparation but acknowledges each part without
   running its callbacks, advancing its weather RNG, or draining due work.

Foreign, busy, duplicate, stale and premature receipts are rejected
before another part executes. A binding cannot replace the level RNG
during an outstanding turn. A callback failure can have changed real
state or consumed due work, so the failed turn cannot be replayed and
subsequent turns are refused; stopping/closing the owner still invalidates
the receipt and saves/releases its queues. An executing callback cannot
close its own partially executing owner. These receipts never give live
queues or RNGs to a worker.

## Exact regression receipt

`StockSimulationPhaseHandoffTest` drives the actual ticketed level and
paired scheduled queues against decoded binary chunk NBT. It registers
saved due block/fluid work on a frozen preparation, runs a block callback
that edits a real held body and schedules new same-tick fluid/future block
work, a fluid callback that schedules a block after that drain, another
frozen turn, and the later normal turns. The block-entity callback changes
the body before weather, real selected ticks mutate cells and consume the
actual injected level RNG, and current position-generator and terminal RNG
values, saved queue receipts and section counts/masks are recorded.
The test also rejects nested/wrong-order/incomplete/reused/foreign-thread
receipts, a mid-turn RNG rebind, and verifies that an authored failed block
callback cannot be rerun, did not drain fluid/BE/weather work, and the
remaining fluid queue is saved on owner close.

The old compiled runtime's direct path, the new direct path and explicitly
separate prepared calls generated exactly the same ordered trace, SHA-256:
`e2860c29097f683f18c415c30ff1506db94cb70e1c2bae69957d18998edd4a99`.
This is a before/after Java owner equivalence receipt, not a declaration
that the current order already matches the entire native world phase.
The separate previously native-validated position selector
(37,840 flags, 80 traces, 15,149 selected callbacks) remains exact.

Passing existing suites: FrozenTicketQueueTest, TicketedStockReadinessTest,
StockNativeRandomTickScanTest, StockRandomCellGroupsTest, ResidentSheepColorTest
(512 mixing/draw checks and five actual Anvil births), ResidentZombieHelmetTest
(46 actual Anvil cases and level/body RNG), and StockLevelRandomOwnerTest
(529 native scalar/seed rows plus real physical three-realm factory
first-weather timers and close/reopen through the new live world caller).

## Source ordering still to port

Native `server/network.calx` runs due block/fluid ticks and raid/drop work
before aging/processing chunk tickets, then natural spawning and chunk
weather, chunk broadcasts and storage upkeep, block events, ordinary
entities, and finally block entities. The Java owner still ages its tickets
and admits chunk work before scheduled callbacks, ticks block entities
before weather, and runs the unbound natural-spawn consumer inside the
resident turn. This handoff preserves that existing behavior; neither
earlier ticket/admission timing nor later block-entity order is declared
native-correct. The next owner milestone needs an actual pre-ticket
scheduled/full check versus post-ticket chunk admission cut, then the
native spawn→weather→events→entity→block-entity route with coherent
resident admissions, including fresh listing/withdrawal and level queue
receipts. Only bind the native ordered candidate/consumer to the
authoritative level RNG with an actual whole-phase trace, including
disabled/no-eligible shuffle draws, cap/structure/plugin/thunder fallback
gates, ordered publication and physical save/reopen. Do not turn on the
regional mode or claim this handoff is the native worker stage.
