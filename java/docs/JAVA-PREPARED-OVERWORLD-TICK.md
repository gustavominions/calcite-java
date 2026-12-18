# Prepared Overworld tick

`PreparedOverworldTick` is an owner-only slice for a single active Overworld.
It takes decoded `LevelData` and `SavedWorldClocks`, with separate block and fluid
tick queues for chunks the caller already prepared. It does not open a world or
own the chunk lifecycle.

The existing `TickLoop` and `WholeRegions` phases supply its ordering:

1. The early ready/pause gate refuses the attempt before updating `TickRate`.
   This is the phase gate in Calx `Regions.tick_whole` and
   `Network.advance_after_packets`; it is separate from freezing simulation.
2. In the global phase, advance the world clocks if the tick rate is running
   and the `advance_time` rule is on, as in `Network.global_phase`.
3. In the world phase, the Overworld's `tickTime` takes its initial game time
   from `LevelData.Time`. It bumps game time and gives due functions the new
   time on a running tick, even if `advance_time` is off.
4. Once the level reaches its scheduled work, collect only ready chunks' block
   ticks and execute their callbacks before selecting fluid ticks. This keeps
   the original ordering if a block schedules a fluid for the current tick.
   Each collection keeps the `MOST_TICKS` cap of 65,536. Frozen simulation
   does not advance game time or select either queue.

`PreparedOverworldTickTest` drives this path on the Java tick owner. Its 28-line
trace is byte-identical to `tools/reference/prepared_overworld_tick_fixture.calx`
against original Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
The native fixture calls the original `Regions.tick_whole`, `TickRate`,
`LevelData`, `Clocks` and `LevelTicks`. It uses a synthetic owner to model the
ordering from `Network.global_phase` and `Network.tick_level`, not the full
server. Both tests run with synthetic data and no world storage or sessions.
The trace covers a blocked attempt, a paused attempt, a single step with the
clock rule off, a frozen tick, a neighboring chunk that becomes ready, and the
clock's fractional carry before level work. Its SHA-256 is
`4ecc7510bf5d7b25c053fb634c1e4ac794af59af5299cf3c6f6130ef81237988`.

The remaining boundary is a live level owner that supplies prepared queues,
current readiness, and game callbacks. This slice does not port those
callbacks, dimension clock overrides, chunk state changes or persistence.
