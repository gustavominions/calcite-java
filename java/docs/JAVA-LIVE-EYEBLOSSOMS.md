# live stock eyeblossom ticks

Native source: `3184491e:src/world/block_updates.calx` CAL-380
`eyeblossom_turn`, `eyeblossom_trail`, the scheduled EyeblossomBlock
dispatch and `src/world/random_ticks.calx` potted transitions.

The dimension's effective Overworld clock follows the pinned stock day
keyframes: open from 12600 through 23400 (period 24000), closed otherwise,
and default (hold state) in Nether/End. Worlds with data-pack changes
are conservatively excluded from this stock-only timeline. The production
factory binds the actual clock and particle/sound publication paths.

A state change uses flags 3, four level-stream doubles for the native trail,
then the section x/z/y and cell y/z/x ordered scan of matching old-state
flowers and native distance delay draws. The existing scheduled-block owner
owns queue deduplication and persistence. Random transformations have long
sounds, scheduled flowers short sounds. Potted transformations never launch
neighbor work. Unpotted transformations refuse a missing FULL neighborhood
rather than committing partial propagation. Native block-change game-event
dispatch remains pending rather than emitting a substitute packet/event.

The physical owner regression checks six neighbor draws across X/Z/Y section
boundaries, existing-tick deduplication without losing its draw, exact trail
payload and sound, potted isolation, actual scheduled callback and saved
relative tick delays. A second fixture opens the actual production factory:
clock boundaries change potted Overworld states and Nether/End retain
DEFAULT, verified by reopening the saved Anvil files.
