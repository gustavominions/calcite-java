# Plain adult vertical gravity ordering

Calx 0a957126's `world/living.calx:ai_start_as` snaps each carried
component below 0.003 before active travel. In `travel_in_air`, an
airborne, default-attribute, zero-input living entity moves the snapped
motion first; `Body.unstuck_move` scales the request and clears the
carried motion if a sticky multiplier is pending. Only afterwards does
travel subtract the default 0.08 gravity and apply
`modified_friction(0.98f32, 1.0f32)` promoted to f64. The Java resident
owner now uses that ordering in a witnessed vertical, gravity-enabled
subset instead of its older pre-move gravity approximation.

The actual gate is restricted to ordinary active adult cow, pig,
sheep and mooshroom, airborne, no carried horizontal motion after
snapping and no AI movement input, no combat/steering/growth,
equipment, effects, non-default attribute records, opaque saved
entities in the admitted column or other special traits. The dry
read proof stays within the admitted column's hard-collider section
margin and the world border, requires a complete held terrain and
overhang shell, and admits only stock air and the already-supported
ordinary web / age-zero berry noncolliders. It still uses the actual
stock collider for the move, refusing any differing/landing result.
No chunk requests are added. At every uncertain state the existing
owner continues its previous path. This is not parity of general
mob AI, other colliders, a landing, fluid/ground travel, transitions
from legacy movement, or full horizontal movement.

Native `Mob`'s `moves = not self.no_ai()` gates travel, so NoAI
must not acquire gravity movement. Its `finish_moves` still supplies
a stationary inside contact, and `inside_walk` still settles the fall.
The same narrow dry-air/sticky witness now handles that stationary
airborne fall contact without changing position or retained (snapped)
motion. Outside this subset it stays on the existing NoAI path.

## Validation

21 physical stock Anvil scenarios, with exact saved position, Motion,
and fall distance against independent source-derived scalar formulas:

- 10 adult dry gravity trajectories (all four species, zero, signed
  0.0029/0.003 snap boundaries, positive and negative initial motion,
  six ticks each; one split by a physical reload).
- 4 web/young berry sequences: following-tick gravity after zeroed
  carried motion, removal before consumption, subsequent unscaled
  move and cold reload forgetting the transient factor.
- 3 NoAI stationary scenes: web/young berry clear the fall, air does
  not; no movement or gravity.
- 4 controls in which a witness must be refused: attribute record,
  opaque boat row, edge margin, or nearby ordinary solid shell.

The old resident owner fails the first gravity-from-rest scenario
(74.92 instead of 75.0 on the first tick). Existing stuck, climbable,
motion-order, held row/slot, fluid fall, corpse, farmland, growth,
zombie helmet, blaze and alert regressions pass. The native source
formulas are reproduced in the test; no fresh native executable or
performance result is claimed.
