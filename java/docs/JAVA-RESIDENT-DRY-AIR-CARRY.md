# Ordinary resident zero-input dry air carry

Reference: Calx `0a957126`, `src/world/living.calx`:
`ai_start_as`, `travel_in_air`, `move_relative_by`, `move_self`,
`emit`, `modified_friction`. `src/world/body.calx`: `collide_move`,
`gravity_now`, `effective_gravity`, `slow_by_block`.

For an ordinary airborne body with no movement input, `ai_start_as`
snaps each carried component with absolute value below 0.003 to zero,
then `move_relative_by` adds positive zero. The requested move is that
three-component carry, not half of the old horizontal motion. In the
stock-air case no collision, step, inside effect or non-unit block speed
multiplier changes the carry. The default gravity (zero with NoGravity)
is subtracted after movement. Horizontal drag is
`f64(1.0f32 * modified_friction(0.91f32, 1.0f32))`, vertical drag
`f64(modified_friction(0.98f32, 1.0f32))`. Crossing the snap threshold
takes effect on the next movement turn.

Extend the previous ordinary adult dry vertical lane to nonzero
horizontal carry only on an airborne entry, without a pending stuck
multiplier, other live residents or nearby players. The existing
adult cow/pig/sheep/mooshroom and lifecycle/input/opaque-row guards
remain. The complete swept body's enlarged shell must be within a
single admitted held column and border/height bounds with proven
stock-air rows. The existing stock collision owner must independently
agree on all three requested components, exact endpoint and no
ground contact. Unknown rows, mixed terrain, a shell reaching another
column, floor, fluid, web, effects, AI inputs and peers are refused
rather than treating an unobstructed endpoint as evidence. The
previous vertical air/sticky and neutral-floor cases and all other
fallback behavior are retained. In this narrow stock-air case the
four nonflapping species cannot emit a block step or swim sound.

`ResidentAirCarryTest` drives six 6-tick real stock resident
trajectories (36 total turns) with raw-position, carried-motion and
fall bits in memory and physical entity Anvil rows. It covers signed
axes and mixed components, positive/negative snap boundaries,
normal gravity and NoGravity, four species and an actual reload.
Six refused inputs leave the original path in place: swept column
edge, nearby solid, web, explicit attributes, second resident and
opaque boat. The old implementation fails the first new movement
(8.7 instead of 8.9 X).

This receipt is for the dry carry and fall state only. It does not
implement general steering, ground horizontal movement, peer
pushing, non-air movement effects, complete movement emission
counters/AI, or prove official multiplayer, speed or a new native
binary match.
