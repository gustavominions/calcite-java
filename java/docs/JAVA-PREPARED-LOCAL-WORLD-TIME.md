# Prepared local world time

`PreparedLocalService.runWithWorldTime` opts a single pose-only local peer
into an in-memory Overworld clock preview. It does not start a listener or
make a default server mode. Bootstrap and configuration work can proceed
before Play, but the phase gate does not advance simulation or consume
queued freeze steps until the owner installs a Play session. The prepared
join still sends its original saved age and advertised clock entries.

The admitted `TickLoop` runs the native order for this slice: update
the tick rate, step global clocks only when simulation runs and
`advance_time` allows it, enqueue an age-only `set_time` every 20 admitted
ticks, then increment age in the Overworld world phase when simulation runs.
A frozen admitted tick still counts toward the 20-tick cadence. A one-tick
step advances the world once while frozen. The peer's existing serialized
writer delivers the age packets. The test compares these packets and owner
observations; it does not assert their ordering against all other packets.

Startup refuses a nonempty saved function queue, a realm clock override,
or nonempty saved block/fluid queues in the prepared Overworld cohort.
This does not simulate other world mechanics, weather, sky or gameplay,
nor send rate-control packets when the embedding caller changes its
`TickRate`. Only the existing pose continuity can write; `level.dat`
and saved clock files remain unchanged.

`PreparedLocalWorldTimeTest` joins through the local peer, freezes after
tick 19, steps once at tick 23, resumes after tick 40, and observes the
native time bodies on ticks 20, 40 and 60. The owner states and bytes
match the same 12-line fixture on original Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80` and
`faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`.
Trace SHA-256:
`ea70bb375d44b5508a198d3002f5b1a4b8e7c4bece72991c2034f2c51adefb61`.
Reproduce by copying `tools/reference/local_world_time_fixture.calx` to
`src/` of an isolated native checkout and building it with Calx
`34c6db6258fa` / LLVM `23.1.5`. It uses real native clocks, tick-rate state
and packet codecs, not a full original server session.
