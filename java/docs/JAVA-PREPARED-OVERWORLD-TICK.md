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

## Snapshot and reload

At an owner boundary, `snapshot` returns the current `Time`, packed clock
payload, and each requested prepared chunk's `LastUpdate`, `block_ticks` and
`fluid_ticks`. These are only the corresponding saved fields, not complete
world or chunk records. A chunk without a block queue is omitted, as in
`Level.ticks_now`; an absent fluid queue writes an empty list. Capture neither
unloads the chunks nor acknowledges any write or clears the clock dirty flag.

`SavedChunkTicks` maps the current block and fluid registry IDs to names. It
reads these canonical fields as saved queues, not as events ready to run. In
particular, running queues save delays relative to the current game time.
Pending entries retain the delay they had on disk until the chunk actually
ticks. Reload restores each queue before unpacking it at its activation time.

The 17-line `PreparedTickSnapshotTest` trace includes raw NBT bytes for
`Time`, clock data, and both chunks' fields. It matches
`tools/reference/prepared_tick_snapshot_fixture.calx` at the same pinned
revision. That fixture uses original `ChunkData.parse/write`,
`LevelData.parse/write`, `Clocks`, and `LevelTicks.pack/unpack` with
in-memory NBT. The replay demonstrates saved queue order, fractional clocks,
and a neighbor's deferred activation: when it activates at game time 42, its
saved two-tick delay is preserved and it runs at 44. Trace SHA-256:
`d8d941721099016687b697c9118607a7949b42f7f77dc02cf10a84b0d373c2ae`.

This boundary does not read or write an Anvil file, choose which chunks to
save, or change native-style partial recovery for damaged save data.

## Weather and sky

For an already prepared Overworld with no sleepers,
`PreparedOverworldTick.updateEnvironment` follows the level's phase after the
global clocks and before `tickTime`. A frozen tick or a type without weather
skips the weather step entirely. With `advance_weather` off, the timers and
random stream do not move, but visible rain and thunder still fade toward
their current flags. Clear weather, timer expiry, bounded random draws, and
the local and global threshold changes use the original order.

The resulting levels feed the existing dimension attribute sampler with the
already-advanced Overworld clock. Its sky light value is then cast from
`15.0F - light` as `Dimension.update_sky_brightness` does, even when
simulation is frozen. The caller supplies the prepared attributes, timeline,
weather state, and level random source. Weather changes are observations, not
network operations.

`PreparedOverworldEnvironmentTest` drives 114 ticks across three cases on
the Java owner. Its 75-line sampled trace is byte-identical to
`tools/reference/prepared_overworld_weather_fixture.calx`, which runs the
pinned `world.weather.advance`, `world.environment.Environment`,
`Clocks`, `TickRate` and `TapedRandom` in memory. It includes the raw random
state, fractional clock/lighting bits, and ordered weather observations when
the rain threshold is crossed both ways. Trace SHA-256:
`5930610d31cfde6ab9db43b767e44f493f5aec94f361e9a80b4139a08bc30387`.

`PlayWeatherSync` translates those observations into ordered client
`game_event` bodies. The fade notifications are limited to the current level.
A rain threshold repeats the two intensity updates after the start/stop event
for the audience selected by the native local/shared rules. In mixed weather,
the wider audience includes only levels without an override.
`tools/reference/weather_sync_fixture.calx` records native weather and packet
bytes in `src/test/resources/wire/weather-sync-779.tsv`.

This does not create weather overrides, select connections, or port
sleep-driven changes, persisted weather, a second clock's sky tracks, or
host integration.

## Resume the prepared level

`PreparedOverworldTick.restore` reads the snapshot's typed metadata and clocks
and registers its block and fluid containers as pending. It neither consumes
a server tick nor rebases any saved delay. The restored state can go into the
existing `WholeRegions` owner with a readiness gate before the rate update.

There are two different chunk gates in original `Level.check_ticks` and
`ticking_of`. A chunk that is already full and ready after post-processing
(`sendable` in Calx) unpacks its queues against the current game time. This
can happen on a settled pass before the tick or during the level's tick when
scheduled work checks chunk readiness. Running the queued work additionally
requires the chunk to be in range and its entities present. The caller supplies
these facts in owner order. `makeSendable` applies the first gate in a settled
pass; `runReadyScheduled` applies it before each collection, then drains only
the chunks that may run. A frozen simulation skips the scheduled-work pass.

`PreparedOverworldResumeTest` and
`tools/reference/prepared_overworld_resume_fixture.calx` consume the same four
NBT projections from `prepared-tick-snapshot-26.4.1.txt`. The original NBT,
chunk, clock and tick codecs then feed a synthetic Calx owner driven by the real
`Regions.tick_whole`. The Java owner runs through `TickLoop` and
`WholeRegions`. The 24-line trace matches byte for byte; SHA-256:
`2a0219f13ee5ba2ab44303c2d77961e9323b37b00fa1bbbabe84e82e828c9025`.
The blocked first attempt leaves game time and the queued single step intact.
The center unpacks against 41, then runs due work at 43 once entities are
ready; the neighbor became ready for unpacking at 42 and still runs at 44.
Both owners start with an explicit canonical `advance_time` value of zero.
Running the saved step and draining the center work preserve the restored raw
clock (1,001 whole ticks, 0.25 partial ticks, nominal rate 0.5) and its clean
state. Re-enabling the rule on attempt five advances the partial ticks to 0.75
and marks the same clock dirty, while game time reaches 44.
No world file, host, actual chunk promotion or entity loading is involved.

## Saved function timers

The original startup reads `scheduled_events.dat` as a separate saved-data
payload (`calcite.calx`, `ScheduledEvents.load`), not from `LevelData.Time` or
either chunk queue. `SavedScheduledFunctions` takes that already-decoded,
valid `data` compound. It preserves time order and tie order, ignores duplicate
name/time pairs, and packs the canonical named and typed function or tag
references again. A missing payload starts dirty; a saved empty list stays
clean. `packed` observes it without marking it clean; `pack` clears dirty as
the original saver does.

`PreparedOverworldTick.tickTime` advances game time before it drains this queue.
No events are removed on a blocked or frozen tick. Once a tick runs, it
delivers the due references in order before subsequent block and fluid work,
even when the separate world-clock rule is off. It preserves the vanilla
quirk that the name of an overdue event can still be cleared after it ran.

The 25-line `PreparedScheduledFunctionsTest` trace matches
`tools/reference/prepared_scheduled_functions_fixture.calx` at the pinned
revision, including identical NBT bytes before the tick, after the step and
after draining. The fixture uses original `Regions.tick_whole`,
`ScheduledEvents` and `LevelTicks` under a synthetic owner.
Trace SHA-256: `02ebc48abdedad1cfbae8ad5bed138a0c1f5b6b8ef488bfca0e0a4c253fb93db`.

The callbacks here identify functions; looking them up in a data pack,
executing game commands, logging partially damaged events, and connecting
the prepared owner to startup are outside this slice.
