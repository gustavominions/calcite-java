# Native scheduled readiness generation and targeted wake

Source Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`world/distance.calx::Simulated.set_level` entered_block_ticking and
`server/level.calx::wake_stalled_ticks`, take_block_ticks /
take_fluid_ticks. The native explicit simulation-distance generation
is separate from positive entry into block-ticking range.

The actual Java distance owner emits a notification only when the
simulation level crosses from >32 to <=32. A simulation-distance
setting change has its own generation; an unchanged setting does not
advance it. This does not create, remove, or alter any ticket or
holder demand. The live simulation binds the notification to both
scheduled queues. Block and fluid collectors keep separate observed
generation stamps so unchanged stalled rows remain dormant; newly
entering keys wake specifically, without scanning the other stalled
keys.

Java also wakes on real stamped block-body publication and admission
to the simulation's own prepared view: the body can become ready
after its simulation level entered range, so that transition must
not strand already-scheduled rows. Waking only re-arms the existing
alarm, never runs a callback. Binding is owner-thread confined and
removed when that actual simulation closes. This bridges the
existing Java body model; no network or region-shard behavior changes.

Java 21 evidence:
- ScheduledReadinessWakeTest directly observes simulation level32
  entry/removal/re-entry and explicit generation, 100 unchanged
  stalled turns with zero readiness calls, one global-recheck call
  and one targeted-wake call.
- Actual TicketedStockLevel + TicketedStockSimulation: two held
  block/fluid ticks first stall outside simulation range; real
  range entry wakes both, they stall again for a missing halo, then
  actual stamped body publication without a range change wakes
  both and produces exactly two ordered callbacks. Subsequent turn
  produces none; closing and rebinding the owner works.
- 15 previous focused suites passed: near/distance (91,091 checks),
  scheduler membership/index/loose/relocated/tie (including pinned
  exact native capped drains and prior digest), weather (335 native
  exact rows), physical partial FULL ticks, sculk cold reopen,
  frozen and prepared tick cuts, physical FULL receipts.
No throughput measurement or new full-revision coverage claimed.
