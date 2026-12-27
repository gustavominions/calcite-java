# #1739 functional witnesses and movable chunk queue

Native change 6ef0c3732f1eec3e38e0ed2cdea62e939de44eb2
("Speed up chunk tracking, scheduled ticks and mob turns") against
native tip 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0. Exact commit
diff and current native source reviewed. Native probes compiled from
actual source using pinned ff3db0fa compiler in isolated symlink tree,
without changes to original source. Java uses existing production
ChunkLevelTracker and ScheduledBlockTicks, not reimplementations.

## Chunk tracking

Native src/test/levels.calx::player_steps copied verbatim into
java/tools/native-witnesses/java1739_levels.calx, with only trace printing and
module name changes. Join, diagonal walk, turn back, distant teleport,
walk, leave. Every level write and the remaining update budget and
queue length after each capped run (0,1,31,3900,MAX) is printed.
Native normal versus deliberate distant spill produces identical
records; the fixture also queues a distant source during a partial
wave and checks signed-i32 extreme coordinate corners (9 reached,
corner level1, queue empty). All native original assertions run.

Java ChunkTrackerBudgetOrderTest runs the existing production
ChunkLevelTracker against the same sequence and assertions. The
native and Java traces match in full (cmp):

- 35,878 writes/budget/count markers, 35,880 total lines.
- 578,322 bytes.
- SHA256 7b30bc573a673365ac0a94a1930775512e25f8f3a3f998d82abb823ee8c395bc.

The independent native-generated digest is asserted in the test.
Java now uses the native 67×67 intrusive queue centered on the first
source of a drained wave (up to 64 priority levels). Signed 32-bit
coordinate translations wrap as in Calx. Movement beyond the window
during a wave transfers the outstanding nodes to the general FIFO in
priority and arrival order; the next wave can reuse the same grid.
ChunkTrackerMovableWindowTest additionally distinguishes actual dense
storage from a correct but always-spilled fallback, including remote
and wrapping windows, all four inclusive corners, mid-wave spills and
the 65-level fallback. No server-throughput claim.

## Scheduled ticks

Native actual TickQueues idle_tick_queues_keep_drain_order from
src/server/region_ticks.calx is reproduced in
java/tools/native-witnesses/java1739_ticks.calx, with prints of input order and
each drain's container key, kind, position, time, priority and sub.
Native runs whole and regional owners, with/without idle shrink, and
verifies exact same six drain records in each mode. 1,160 bytes
combined native trace SHA256
4276950cd39f4450e97b66f520550200712130f7ac6cdb3271c0cc346308e764.

Java IdleScheduledDrainOrderTest exercises actual whole-level queue:
register six empty chunk containers, unload them all, register saved
delay records in native OpenHashSet's captured iteration order,
unpack at time10 and collect three pairs at time11. Queue and next
table empty at completion. Full Java trace matches native
whole/no-trim 13 lines / 291 bytes, SHA256
eb67e576095d24dffd7065265e1d9c64bdaca2219f3218508b13b0e029b64c32.
The test asserts the actual native text. No Java regional queue
ownership or idle capacity-release claim. The new native
idle_ticks_release_only_container_index specifically preserves loose
relocated next_tick entries across shrink and clears them later on
add; Java has different collapsed alarm/collect staging and already
has relocated tick regressions. No claim of internal loose/sweep
state parity.

## Other parts

Native level/world/ticks changes release empty storage/indexes without
discarding pending save, update, light and tick work; do not change
logical order. Native structure-spawn reference caching and random
tick row scans are work-reduction changes. Native mob changes in
world/entities.calx compare refreshed hot/cold reads after gear,
chunk, mount, portal setting, removal/unload changes between peek
and turn; existing Java LiveResidentMobs owner uses ResidentTurns
snapshot, separate listed/ticking sets and actual loaded resident
effects. Existing listed-despawn/late-death/corpse tests pass.
The native hot-row peek/lend/rider/portal/split owner path is not
represented by this Java implementation, so not claimed. Native
zero-bit Full palette test and random bitmask scanner optimization
are separate performance work. No production optimization or
allocation claim here.

## Tests

11/11 targeted suites passed:
new ChunkTrackerBudgetOrderTest, IdleScheduledDrainOrderTest;
ChunkLevelTrackerTest, ScheduledTickTieOrderTest,
RelocatedScheduledTicksTest, LazySavedTickMembershipTest,
ChunkTicketsTest, TicketedStockReadinessTest,
ResidentListedDespawnTest, ResidentCorpseTravelTest,
ResidentLateDeathGrowthTest. Raw outputs test log regression.log.
No user-facing server/playability or speed claim.

Patch functional-witnesses.patch contains only new standalone tests.
SHA256 c756ca9c28c0077a72ccb6cd5b3a010876820e69b268d86f07335deee9ba49e7.
git apply --check against integrated Java-port succeeded.
