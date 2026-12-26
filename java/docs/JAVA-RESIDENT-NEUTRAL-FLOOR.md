# Ordinary resident vertical travel on neutral floor

Native reference: Calx `0a957126`, `src/world/living.calx`:
`ai_start_as`, `travel_in_air`, `move_self`, `check_fall_dy`,
`fall_checks`, `fall_on`, `fall_damage`, and `modified_friction`;
`src/world/body.calx`: `collide_move`, `bounce_after`, `restitute`,
`slow_by_block`. The existing dry no-input adult resident lane covered
unclipped motion, not the ordinary neutral floor case.

The living travel moves the snapped old Y component before gravity. If
it collides downward on a neutral block, `Body.restitute` stops its Y
delta; the subsequent living gravity/air drag still runs. For the
default gravity and drag attributes the carried Y after landing is
`(0.0 - 0.08) * f64(1.0f32 - (1.0f32 - 0.98f32) * 1.0f32)`,
not zero. Reaching exactly the floor with an unchanged request does not
set grounded; the next downward request can land. Accumulated fall
uses actual displacement and settles once where the collision sets
grounded. A zero requested movement by an owned grounded ordinary body
can clear grounded, because the source still updates its ground state.

Extend only the existing no-input, plain-adult cow/pig/sheep/mooshroom
lane (not the NoAI branch). The live stock collision owner must witness
the same held column and border/height bounds as the dry-air lane.
Conservatively require the entire enclosing collision shell to contain
only stock air or complete uniform neutral full-block rows (stone,
dirt, bedrock, ordinary grass block) below or at the feet; no unknowns,
fluid, special shapes, sticky effects, lid/piston, partial floor,
custom factors or other supported hard-collider uncertainty. The actual
stock collider must agree with the witnessed requested or clipped
vertical endpoint and ground flag. A saved grounded entry must have
feet exactly on the witnessed top. This covers dry approach, exact
touch, landing and subsequent neutral-floor rest/vertical departure;
the existing resident landing owner still resolves fall settlement
and damage. In all other circumstances the previous implementation
continues unchanged. Horizontal travel, general bounces, sloped or
irregular terrain, other species, broader AI, custom attributes,
fluid/ground transitions and overall simulation parity remain outside
this receipt.

`ResidentNeutralFloorTravelTest` drives eight source-formula trajectories
and six refused cases through the real active resident owner, held stock
chunks and physical entity Anvil writes, comparing raw Y/delta/fall bits,
ground, and health, including one reopened trajectory. It covers four
species, four neutral floor blocks, exact touchdown, actual landing,
rest, zero/snap, upward departure, nonzero accumulated damage and
incomplete floor/edge, slime, attributes, ceiling, and fluid refusals.
The old owner fails its first landing (saved Y motion `0.0` versus the
source's `-0.0784000015258789`).

This is a source-formula and Java physical-owner regression, not a fresh
native binary comparison or a speed measurement.

## NoGravity in the same dry vertical lane

At the same Calx pin, `Body.gravity_now` returns zero for a saved
`NoGravity` body; `effective_gravity` returns it unchanged when the
body has no effects. This does not bypass `Living.ai_start_as`'s
0.003 snap, the collision/fall step, or the final f32 drag in
`travel_in_air`. The previous Java fallback applied f64 0.98 directly
to unsnapped motion. A pig leaving with +0.4 therefore carried
0.392 instead of 0.3920000076293946 after its first dry turn.

Both the held air/contact and the neutral-floor witnesses above now
use zero effective gravity when that saved flag is set. Four airborne
and four floor trajectories cover all four species, threshold crossing,
sub-threshold rest, exact touch and clipped landing, damage, and
Anvil readback/reopen. Two negative fixtures retain the separate NoAI
and explicit-attributes behaviors. This does not widen the allowed
species, shapes, attributes, movement inputs or fluids; no native
binary, benchmark, or full multiplayer equivalence is claimed here.
