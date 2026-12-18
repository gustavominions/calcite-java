# Whole-level tick order

`WholeLevelTicks` is a detached owner for one shared game-time value. It
visits active dimensions in the pinned Calx `Network.all_levels` order:
Overworld, End, Nether, then the remaining active dimensions in registration
order. The Overworld is slot zero; the list is chosen once for each world
phase. This is Calx's deterministic order, not a claim that every vanilla
run visits the End and Nether in the same order.

Each level can observe the shared time before and after its time boundary.
Only the Overworld bumps it, on a running tick. Its due-work callback and all
subsequent levels see that new value. A frozen simulation still visits its
levels with unchanged time and does not call due work. This is independent
of the separate world-clock rule; the caller's whole-owner gate decides
whether to enter the world phase at all.

`WholeLevelTicksTest` drives `TickLoop` and `WholeRegions` with a deterministic
clock, independently of any host. The Calx reference at
`tools/reference/whole_level_tick_fixture.calx` drives the original
`Regions.tick_whole` and `TickRate`; it uses the pinned `Network.all_levels`
selector on dimension IDs/activity, and just the time pivot of
`Network.tick_level` on detached state. The selector body was compared
against original `2246d8100a78d9ab7784a3907e5d95fb0e051c80` after the field
substitutions; it is not a run of the original full world.

The 57-line trace matched byte for byte. A blocked attempt does not take
the queued step; the accepted frozen tick leaves all levels at 42; the
remaining running ticks visit the newly active or inactive dimensions in
order and reach 44. Trace SHA-256:
`94351ba1dc9c86f1e7f112a06f51e316f03af8325b91c91104949970181220e7`.

No level simulation, data loading, or host integration is selected by this
component.

## Saved timer callbacks with multiple dimensions

The typed `tick` overload accepts the owner's existing
`SavedScheduledFunctions` queue. It publishes the newly incremented game
time through `Work.timeAdvanced`, drains due function and tag references
one at a time, then returns to Overworld work. End, Nether, and custom
callbacks observe the new time afterward. Frozen or unaccepted ticks do
not drain the queue. This overload neither resolves tags nor executes
commands.

`WholeLevelScheduledFunctionsTest` exercises the accepted/rejected phase
boundaries in the real Java `TickLoop` and `WholeRegions`. Its detached
Calx companion `tools/reference/whole_level_scheduled_functions_fixture.calx`
runs the original `Regions.tick_whole`, `TickRate`, and `ScheduledEvents`
from `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It projects only the
relevant parts of `Network.global_phase`, `all_levels`, `tick_level`,
`tick_schedule`, and `schedule`, not the full native server. The projection
publishes time for every registered slot, including inactive dimensions,
before invoking any timer.

A one-tick delay scheduled at the old time in global work is due the same
step. The same delay scheduled by a due callback waits through a frozen
tick for the next increment. An earlier callback clears a later event
before it can fire. A dimension enabled before a world phase appears in
the selected order and sees the new time. The 45-line traces matched
byte for byte; SHA-256:
`5782e2a585c5d8cbe7cd7b51ebe5ed8dadd4cc64a54546d8f880a1f21beedad7`.
