# Ordinary dry moving residents: sticky contacts

Pinned source: Calx `0a957126`, `world/living.calx:ai_start_as,
travel_in_air, move_self, emit, step_on, web, berry_bush, check_fall_dy`;
`world/body.calx:collide_move, unstuck_move, effective_gravity,
make_stuck, accumulate_fall, moved_across, across_enough`;
`world/mob.calx:inside_walk_resolved`.

For a stock ordinary zero-input adult, snap each carried motion component
whose magnitude is below the **f64** 0.003, add zero as native relative
travel does, consume any old transient stuck multiplier, and resolve the
actual move. A consumed multiplier scales this move and zeros carried
velocity before the post-move gravity and f32-derived friction. After
the move, ordered distinct sticky contact sets the next multiplier and
resets accumulated fall, then the body adds its actual downward move
distance. The native multiplier is not persisted in the entity row.

Native mature berry damage depends on the **actual** lateral displacement
from the start of the tick. The promoted **f32** 0.003 damage threshold
differs from the f64 snap threshold. A sufficiently small or purely
vertical move can therefore safely enter every stock berry age without
a missing damage event. The existing ordinary web and age-zero berry
multipliers are unchanged.

The new owner requires the actual passive stock adult (cow, mooshroom,
pig, sheep) with its prior lifecycle/input guards; resident and complete
terrain shell must already be held and isolated. Air, web and admitted
berries must have empty collision shapes and unit movement speed; the
existing collider must agree with the full three-axis request, endpoint,
carried displacement and no landing. Non-climbable airborne web/berry
cannot emit the native step sound/event. A new dry-inside receipt requires
an actual sticky visit or consumption of a real earlier contact. A remote
cobweb in the search shell is not a movement witness. This preserves the
previous air and vertical lanes, settled floor lanes and climb exits.

Positive mature berry lateral damage, powder snow, fluid, unknown/wet
state, blocked or stepped movement, custom block effects, lower-level
host authorization, and nonordinary bodies remain outside this receipt.
No vanilla/client/whole-game parity or timing claim follows.

## Validation

`ResidentDryInsideCarryTest` checks source-derived raw f64 position,
carried delta, fall and health for 624 actual stock owner turns, 104
physical entity Anvil reopens, four admitted species and both gravity
flags. The held fixtures cover contact retention/removal, cold loss of
the pending multiplier, all four berry ages, the small actual horizontal
threshold and ordered web then berry. Six refusal controls exercise
positive mature berry movement, powder, fluid, solid, remote-only sticky
state, and an unheld column. Explicit adjacent raw f32 threshold controls
prove the difference from the snap threshold.

Against the pre-slice implementation the first ordinary web trajectory
fails at the first horizontal position. The updated owner passes the
entire matrix plus the existing `ResidentNoAiStillContactTest`,
`ResidentStuckContactTest`, `ResidentAirCarryTest` and
`ResidentClimbExitTest`. These are physical Java tests checked against
native source order, not a newly executed Calx binary recording.
