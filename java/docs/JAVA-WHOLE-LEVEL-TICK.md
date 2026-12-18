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
