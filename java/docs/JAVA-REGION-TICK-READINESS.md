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
