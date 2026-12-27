# Native scheduled container index and idle release

Source: `world/ticks.calx::LevelTicks` (ct_slot, put_raw, take_raw,
shrink_idle), synchronized Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.

The actual Java block/fluid scheduled queues now own an indexed vector
of held containers and parallel keys, a chunk-to-slot table, and a
lazy 128×128 dense chunk window for [-64,63] in both coordinates.
Replacing a container leaves its slot intact. Removing one moves its
tail into the vacated slot and repairs both indices. Reading a
near-origin container after grid initialization does not hash.
The owner releases the container storage after its final registered
chunk has saved and withdrawn. This does not release the independent
next-tick table, due alarms, stalled records or relocated tick rows.
No change to the cap or tie ordering, cycle clock, simulation
eligibility, or persistence format.

Java 21 evidence:
- ScheduledContainerIndexTest exercises 12,000 deterministic register,
  replace and remove transitions and 720,000 membership/saved-body
  checks across every near/far edge and swap direction. It also
  checks the source native idle_ticks_release_only_the_container_index
  fixture's relocated next-tick row survives repeated idle shrink and
  an empty held container prevents shrink.
- Java's current collapsed alarm/collect staging settles the stale
  relocated row on collect, not the native due_fast/sweep_at
  intermediate state. No claim of equivalence for that split.
- IdleScheduledDrainOrderTest produced its original six native rows
  / 291 bytes unchanged. RelocatedScheduledTicksTest and
  ScheduledTickTieOrderTest passed.
- StockPartialChunkTicksTest (actual FULL Anvil admission/edit/cold
  read), StockScheduledSculkTest (6 ordered phase edits and exact
  persisted queues across cold reopen), FrozenTicketQueueTest passed.
- The larger TicketedStockReadinessTest is blocked on the same
  pre-existing TicketedStockWorld.close null-items NPE on both
  pre-index and candidate builds; not attributed to this patch.

No throughput claim, no region-shard ownership claim.
