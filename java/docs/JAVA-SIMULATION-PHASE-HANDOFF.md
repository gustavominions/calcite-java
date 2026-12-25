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

## Source ordering: scheduled before ticket aging

Native `server/network.calx` runs due block/fluid callbacks before
aging/processing chunk tickets. The live Java world now opens its held
cut before consuming scheduled work; it ages tickets, advances ready
workers, settles block bodies and refreshes queues afterwards. The
legacy direct simulation entry still delegates in its former order.
The expiry test executes the due block and fluid on the last valid
ENDER_PEARL turn, and a completed but not accepted worker cannot
contribute to that turn's due callbacks. The physical live world test
also freezes two turns, drains exactly the two scheduled callbacks on
expiry, and reopens Anvil with the one future block delay preserved.

Native ticking readiness also checks resident entity admission and has
plugin/postprocessing-driven arrivals; these are not yet equivalent.
The actual supported level path now runs weather, block events,
resident motion, block entities and lids/storage in native relative
order. With actual stock recipes and a physical Anvil fixture, the note
event observes only the pre-existing drop before motion; the cooked
campfire item is born after resident motion (Age=0, PickupDelay=10),
then advances on the following turn, with exact cold-reopen state.
The legacy direct simulation keeps its original exact hash. Failed
owner callbacks fence the receipt and cannot be rerun.

Native player/body interleaving by entry order, broadcasts/other
storage and spawn stages remain distinct gaps. Shared RNG and candidate
binding, regional workers and ordered worker publication are not
activated or claimed.

## Weather membership and table order

The source-order world now selects weather columns by the native
DistanceManager entity-ticking-range (level <=31), in the original
open-addressing table iteration, filtered to held sendable block bodies.
A loaded level32 boundary is excluded; a block-ready level31 body
without a complete resident list still participates. The legacy direct
simulation retains the older selector for its existing test contract.
Twelve native tracker histories and six actual Java multi-column
weather turns match the native DistanceManager + BlockRandom +
LegacyRandom fixture (335 lines, 33,604 bytes, SHA-256
`70128cdf4328df4ea64f17d3af8d379b60e36e4ed72d8a6b1d4a6ed24f8310c2`).
The held-ready filter is the authored fixture, not native Level execution.
The native spawn candidate shuffle and live shared RNG remain unbound.

## Natural phase before weather

The source-order turn now fences a single natural-spawn stage between
ticket advancement and weather. Actual resident loading precedes state
counts and the source candidate iteration uses the current entity-list
cut. Only non-thunder disabled/no-listed shuffle-only cases borrow the
shared level RNG. The pinned native Level witness's 121-candidate
shuffle terminal seed, 109379827217178, matches the actual Java callback;
a held but unlisted partial cut, enabled and thunder fallbacks, weather
trace and real item age/pickup persistence pass. Enabled candidate
attempts retain their independent RNG; thunder retains its prior
candidate behavior. Native inhabited counters, unsupported categories,
strike/special-spawner ordering and player interleaving remain gaps.

## Inhabited time

The current authoritative candidate cut records one inhabited increment
per confirmed sendable body before its attempted natural-spawn origin.
Even disabled/no-listed centers receive the exact shuffle-order
callback; the active fallback keeps its independent RNG.
The counter is accumulated in the held chunk owner, exposed by the
current live snapshot but never by changing the durable CAS before-image.
Ordinary saves merge the owner counter. Empty-queue checkpoint,
pinned/unpinned retirement and close/reopen preserve it without a write
for each increment. Physical fixture A/B 10/20 → 15/24, injected refusal
retains pending and independent body writes, no duplicate increment.
Thunder strike ordering and local difficulty consumers remain unported.

## Local difficulty

The actual owner captures base difficulty, global overworld default
clock and effective realm moon once at the natural spawn phase.
Inhabited time is then read from the current held body per candidate;
unloaded bodies use native zero inhabited/moon. Stock moon timeline
uses discrete phases, not the day clock or wall time. Native scalar
witness 3,200 rows, 148,920 bytes, SHA-256
`495ed02e23a56d35416c6f7e7b08d7424ea3e1f51ed589692cbe53c4f0ef4057`,
matches exactly. Real split global/realm clock and physical pending
inhabited test confirms no new RNG. Existing Easy zero-special zombie
finalization consumes the scalar with unchanged 3,072 native tapes;
Normal/Hard body constructor finalization and common entity seed
owner are not activated.
