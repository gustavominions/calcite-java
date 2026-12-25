# Dropped-item landing settlement

Source: Calx 0a957126 (CAL-3046, #1785), `world/item_entity.calx`,
`world/body.calx` and `world/entities.calx`. The item turn's
`applyEffectsFromBlocksForLastMovements` still settles fall on skipped
movement turns. `Body.land` resets the fall once and `keep_acted_as`
consumes one level random float for a nonliving body's farmland
landing without trampling it. The draw is unconditional for any positive
fall, independently of whether it would trample if the body were living.

The Java item owner now also settles a saved pending fall on a resting
turn without taking an extra movement step. The existing stock landing
support selection distinguishes farmland (including all moisture states)
from honey, so the active dimension simulation advances its own random
stream once for a positive dry item fall. Water still resets the fall,
a zero fall does not trigger the landing effect, and a honey landing
still publishes its existing slide effect once. The farmland block is
not changed. The persisted fall is reset before the next tick.

`ResidentWaterFallTest` exercises 22 directed item lifecycles in real
loaded stock columns with the dimension simulation's seeded random and
physical entity Anvil saves/reopen. It checks the exact number of float
draws, subsequent random words, unchanged farmland and one-shot honey
effects; existing swept-water vectors and eight item landing/reopen
cases remain unchanged.

Scope: dropped items on the supported stock body path, not a port of
the complete native moving-block displacement history, live piston
and shulker pushes, game-event/sensor dispatch, other nonliving types
or mob trampling.
