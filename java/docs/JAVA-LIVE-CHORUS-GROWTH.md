# live chorus growth

Native source: `src/world/random_ticks.calx` (CAL-380, #1647), its plant
connections and survival checks in `src/worldgen/survive.calx`, and scheduled
survival checks in `src/world/block_updates.calx`.

The stock live random-tick owner now grows chorus flowers vertically or towards
the drawn horizontal directions, preserving ages, pillar draw bounds,
branch order, successful-write events 1033/1034 and flags 2. Neighbor shape
updates connect plants to the newly committed flowers. Both stock support tags
are end stone in the pinned 26.4.1 resources.

The ticket-owned editor handles persisted writes and publication; missing
columns stop the growth before any RNG draw. Unsupported replacements do not
publish successful growth events. The scheduled survival path delegates
removal to the existing stock drop-owning displacement path. This is not a
port of plugin change guards, custom support tags, or of all plant loot/event
parity. The physical test runs seeded-draw traces against real Anvil saves
including a branch that crosses a chunk boundary.
