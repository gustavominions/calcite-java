# Native scheduled loose row sweep and readiness cut

Source `world/ticks.calx::LevelTicks` due_fast, settle_before,
sort_due, note_tick_next, and `server/level.calx` take_block_ticks and
take_fluid_ticks, synchronized Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.

The Java whole-level owner now records the earliest loose key
(relocated position or replaced empty container) and a deferred sweep
time. Heap discovery is separate from sorting/removing due table
keys. A loose sweep inspects all affected keys, re-times future heads
without reordering slots, removes orphaned rows using the original
iterator ordering, and recomputes the earliest remaining loose key.
Mutation settles an outstanding sweep against the *prior* containers
before adding, removing, unpacking, scheduling or clearing work.
Idle container shrink itself leaves it staged. Unconsumed live due
ticks stay in the table; alarm compaction excludes stalled keys.

Actual TicketedStockSimulation block/fluid draining now checks
readiness only for due candidates (instead of enumerating every
prepared chunk to build the ticking set twice). When no candidate can
run, the source level path keeps the loose sweep staged until a later
mutation/turn. Block-before-fluid and intervening body checks are
unchanged. The standalone eager collect retains its explicit drain
semantics. Native ticking-generation invalidation is not implemented:
the live Java owner deliberately still rechecks stalled entries each
pass. No regional shard or performance measurement claim.

## Java 21 evidence

ScheduledLooseSweepTest reproduces the native
idle_ticks_release_only_the_container_index deferred due_fast/sweep
fixture, including the later unrelated far add clearing the orphan
row without an explicit drain workaround. Covers two differently
timed orphan keys, deferred mutation and retiming, live/stalled wake,
256 earlier heads through heap compaction, and 256 unrelated held
containers that never cause readiness checks. No fresh native
executable run is asserted.

Ten prior suites passed: LazySavedTickMembershipTest,
ScheduledDominantPlacesTest (54,784 checks and unchanged ordered trace),
ScheduledContainerIndexTest (720,000 membership checks),
IdleScheduledDrainOrderTest (six pinned native exact records),
RelocatedScheduledTicksTest, ScheduledTickTieOrderTest,
StockPartialChunkTicksTest (physical FULL Anvil/cold read),
StockScheduledSculkTest (6 ordered phase edits and exact cold queues),
FrozenTicketQueueTest and PreparedTickSnapshotTest.
