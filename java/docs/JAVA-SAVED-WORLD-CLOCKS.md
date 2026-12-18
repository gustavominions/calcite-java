# Saved world clocks on the owner

`SavedWorldClocks` takes the already-decoded `data` compound of
`world_clocks.dat` and returns detached state for the two pinned vanilla
clocks. Missing files start dirty, while a present empty compound gives
clean defaults. This strict path rejects unsupported or malformed records
instead of trying to reconstruct the original codec's partial results.

In the original `Network.global_phase`, the clocks advance before the levels
tick, and only when the tick-rate manager is running and `advance_time` is on.
The detached Java step follows the same float addition, floor/carry and
paused-clock behavior. Packing the next state omits default fields and
retains each paused clock's nominal rate.

The Java fixture checks ten snapshots, including primitive float bits, against
the pinned `world/clocks.calx` implementation. The native fixture source is
`java/tools/reference/world_clock_owner_fixture.calx`; it imports the original
clock module and executes no network or world I/O.

This does not yet attach the step to a live saved level. The saved-world
bootstrap still reads static clock values; world tick integration,
per-dimension override clocks and asynchronous saves remain outside this slice.
