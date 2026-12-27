# Ordinary retained dead bodies in dry sticky cells and neutral collisions

Pinned Calx `0a957126`, CAL-3051/#1785 and #1829:
`world/mob.calx:inside_walk,tick_thinking_after_fox`;
`world/living.calx:ai_start_as,travel_in_air,check_fall_dy`;
`world/body.calx:unstuck_move,restitute,moved_across,accumulate_fall`.

The crucial native difference from a living body is in
`Mob.inside_walk`: after `Body.finish_moves`, a dead body supplies an
*empty* inside contact list. It does not call web or berry living
effects, does not arm a new stuck multiplier, does not reset a saved fall
on those contacts and cannot take mature berry damage. Its ordinary
immobile AI gate still permits residual travel; NoAI suppresses travel
but not the native small-component snap. The already admitted stationary
chicken and blaze use their existing different falling delta order.

The retained ordinary corpse now admits held dry web / all four berry
ages. Collision boxes must be empty, speed factor one, fluids absent,
and at least one sticky cell must meet its deflated swept body. A remote
sticky cell does not suffice. The production collision collector must
agree with the exact nonlanding endpoint and displacement. New contact
checking does not install any living-side effects.

The active ordinary corpse also uses the previously implemented dry
airborne neutral cube collision receipt (stone/dirt/bedrock/nonsnowy
grass) and native signed restitution before normal gravity/drag.
Existing NoAI, ordinary lifecycle, peer/owner, held/border, no equipment,
no impulses and vanilla shape gates still apply, and no new terrain
tickets are taken. Positive landing effects, nonordinary or opaque body,
fluid, powder, mixed geometry and stepped movement remain outside.
Dead bodies still retire without movement on the terminal base turn.

## Validation

`ResidentCorpseDryContactTest` drives 750 actual retained death turns
and 180 physical Anvil cold reopens. Five active stock species and seven
NoAI species include all supported berry ages and web, mature cross-axis
movement, both gravity flags, stationary chicken/blaze snap ordering,
neutral signed wall faces/corner/ceiling, saved fall, death age, no
living stick, preserved health zero, no body RNG draws and cold signed
zero conversion. Five additional physical refusal/removal cases cover
water, powder, explicit attributes, opaque saved neighbor, terminal death.
The previous owner freezes the first ordinary active web corpse.

The native source supplies the order and arithmetic; the tests use the
actual Java body and Anvil owners, not a fresh executed native binary.
