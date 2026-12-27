# Airborne ordinary resident contact with neutral full cubes

Pinned Calx `0a957126`: `world/body.calx:collide_move,
bounce_after,restitute,equal,set_on_ground,on_pos`;
`world/movement.calx:collide_with`; `world/living.calx:travel_in_air,
move_self,step_on,check_fall_dy`; `nbt/tag.calx:number_double`.

With no steering input, a supported ordinary adult's pre-move snap and
relative travel provide the exact request. Native collision clips Y
first, then the larger horizontal request (X wins a tie). The horizontal
hit condition is `abs(resolved-asked) >= f64(1.0e-5f32)`, so a clipped
position does not always mean that its carried velocity was blocked.
With the ordinary zero bounciness, a true horizontal collision changes
the carried velocity to `-requested * 0.0`. An upward clipped Y uses
`(0.0 - requested) * 1.0 * 0.0` before subtracting gravity. Preserve
these signed zeros while the body is live and in its newly written
Motion; the native saved numeric tag reader canonicalizes a signed zero
on cold load, as the existing resident-motion reference also verifies.

The active owner now extends its proven ordinary adult dry-air lane to
an airborne collision or exact tangent contact with stone, dirt, bedrock,
or stock nonsnowy grass full cubes. Every state in the same existing
held swept shell must be proven air or a neutral cube with its default
factors and no fluid. A remote solid alone is not evidence. The new
receipt invokes the existing production collision collector and axial
clip with the native signed restitution option. The other legacy
movement callers retain the old option. Existing body, lifecycle,
peer, availability, border, and finite request guards are unchanged.

The ordinary airborne unmodified body cannot emit a native block step
event on those nonclimbable surfaces. Its speed multiplier stays one.
Initial solid overlap beyond the collision epsilon, downward landing,
steps, positive bounce, non-neutral geometry, webs/berry/fluids in this
receipt, unheld shell, nearby unsupported peer, and pending sticky
multipliers remain refused. Existing floor and dry-sticky lanes retain
their own behavior. This is neither a general collision/AI port nor a
whole-server/client parity result.

## Validation

`ResidentNeutralCollisionCarryTest` compares source-derived raw f64
positions, signed carried components, gravity/drag, fall distance and
health through 440 actual owner turns, 112 physical entity Anvil reopens,
four stock adult species and both gravity flags. It covers each X/Z
face, four signed two-wall corners, a ceiling, a one-column corner with
both axis priorities and the tie, plus near-horizontal hit differences
above and below the exact native f32 threshold. Eight geometry controls
refuse landing, initial overlap, ice, honey, web, water, unheld shell and
remote-only solid.

The pre-slice implementation fails the first X position of the first
west-facing wall trajectory. The new implementation passes the matrix
and all nine focused regressions (dry inside, stationary NoAI, air
carry, stuck contact, climb exit, floor carry, held seam, local peer,
motion/rotation). Expected movement arithmetic follows native source;
no new native compiler executable or whole-server performance claim is
made.
