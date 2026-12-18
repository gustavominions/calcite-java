# Frozen level tickets and due work

The level's scheduled block and fluid pass comes before ticket maintenance.
`ChunkDistanceManager.beginTicketPass` starts that maintenance by running the
first distance update and, only on running simulation ticks, aging the active
tickets. The level remains responsible for draining dispatcher and owner
tasks, reporting completed preparations, and finishing the distance pass.
A frozen tick skips scheduled work and does not age tickets, but still
takes the distance pass.

`FrozenTicketQueueTest` runs a real Java `TickLoop`, `ChunkDistanceManager`,
`ChunkTickets`, and two `ScheduledBlockTicks` queues. In the first of two
frozen ticks, a forced ticket reaches a holder waiting to tick its entities.
A separate temporary ticket keeps its remaining lifetime through both
frozen ticks. On resuming, the block and fluid are due at 51, but the holder
is still waiting when the queues are checked. Its readiness completes
afterward. The next tick executes both once at 52, retaining their original
trigger time, and then expires the temporary ticket. This test supplies
the already prepared chunk and the time of entity readiness; it does not
generate terrain or run entities.

The 18-line trace is identical to
`tools/reference/frozen_ticket_queue_fixture.calx` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`, with original
`Regions.tick_whole`, `TickRate`, `DistanceManager`, `TicketStorage` and
`LevelTicks`. The fixture composes the detached ordering from
`Network.tick_level` and the purge/update rule of `Level.tick_tickets_with`;
it does not run the full native level. Trace SHA-256:
`0f5f115bfafa468bc9ebd011b182c22a47bef760af70260e592214b101f80861`.
