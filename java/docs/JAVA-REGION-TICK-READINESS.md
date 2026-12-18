# Scheduled ticks and region readiness

A chunk's ready-to-run state and its region ownership are separate. The
generation-aware `ScheduledBlockTicks.collect` remembers due containers
excluded by readiness. A region change does not reset that state. The next
pass retries a stalled chunk after a readiness-generation change or an
explicit `wakeStalled` notification. A newly indexed head wakes it as well;
scheduling an already queued position and kind does not.

The existing three-argument collector still checks current readiness on every
pass. The generation-aware collector keeps the one level-wide due table and
lets the caller select the owner of each drained container after a layout
change. It does not rebuild queues at the barrier or use separate tick budgets
per region. It does not create region storage or wire readiness notifications
to a host.

`RegionTickReadinessTest` and `tools/reference/region_tick_readiness_fixture.calx`
compare this behavior with the original `RegionTicks`, `TickShard` and
`TickOrder` in Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`; the
native fixture moves the actual queue containers and matches at one and four
workers. Both queues stall at game time 42. A ticket shift moves the stalled
chunk from global to a region, and the newly eligible chunk still cannot run
without a wake. An explicit wake lets fluid work run with its original trigger time;
a fresh readiness generation later lets block work run under a shared cap.
The neighboring chunk stays pending until unpack and keeps its saved delays.

The 13-line traces match byte for byte:
`2af7277182d952d285c91338f2d3c8e928014e683c5893972b6fa58db1abb674`.
No world loading, post-processing or host is involved.

## Owner readiness feed

`LevelTickReadiness` is opt-in for an owner with already prepared queues.
Supply each simulation tracker update in order: crossing from above 32 to
32 or below queues a wake for both schedulers. Apply those wakes just after
the distance update and before either drain. An actual entity attachment
wakes both immediately without advancing the epoch. An actual ticking-body
promotion wakes both and advances the level epoch. An explicit simulation
distance update also advances the epoch; a demotion or region layout change
does not. The drain still requires simulation range, the attached ticking
body, and attached entities (unless the level does not load entities).

The caller registers and unpacks any prepared containers before each drain.
Blocks and fluids remember the last epoch separately, and only after the
ready gate and freeze check does the relevant pass acknowledge the epoch.
Block callbacks run before the caller checks readiness again for fluids.
Frozen upkeep can report real readiness edges without consuming either
queue's cursor. This is not a holder-ready or client chunk-ready adapter.
No existing owner is connected to it.

`LevelTickReadinessTest` uses the actual Java `TickLoop` and `WholeRegions`.
The detached `tools/reference/level_tick_readiness_fixture.calx` uses the
actual Calx `Regions.tick_whole`, `TickRate`, `Layout` and `LevelTicks` at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It projects the source edge
rules of the distance tracker/level and does not execute the full level.
The 22-line traces matched byte for byte:
`889d1f4cbaa7a3e1753e43f6dedccf85822902726e1071a2b9e4e9fe83a13f01`.
The freeze and layout change leave a pending epoch unacknowledged. Entity
attachment between the two passes releases fluid work immediately and block
work next tick, both retaining their original trigger. Each targeted wake
was also tested independently without a new epoch.
