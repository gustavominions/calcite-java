# Pinned global tick start and clock proposal comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`tick_clock_reference.calx` into that checkout's `src/`:

```sh
CALX_CHECK_THREADS=1 CALX_LTO_JOBS=1 calx build --release src/tick_clock_reference.calx -o /tmp/tick-clock-reference
/tmp/tick-clock-reference
```

The real upstream `player_callbacks` producer fires `tick_start` only
globally, using `world.game_time` as signed TAG_Long `tick`.
The fixture mirrors that input construction and exercises original
HostBox, ABI 6/74/75/76/77/196, and effect collection. The event's tick
is noncancellable and read-only. ABI 196 is separate: capability and
scope checks precede world-handle, signed tick, phase, world and clock
support checks. An OBSERVE priority cannot mutate the event but, with
the capability and writable world snapshot, can submit a time-change
intent. The three accepted intents remain ordered, charge 304 bytes
each and do not alter this event's input. A negative return discards
the proposals and their recorded charge.

Java tests exercise a bounded thread-confined loan in a real Java
scheduler coordinator callback. This is not a claim about original
producer ordering or live clock writes. The default Java core still
refuses unsupplied clock state. Neither fixture applies time, publishes
world changes, sends time packets, loads a plugin or adds a live event hook.
Upstream schema declarations alone are not treated as evidence that
`tick_end`, `chunk_load`, `chunk_unload` or `weather_change` are fired.
