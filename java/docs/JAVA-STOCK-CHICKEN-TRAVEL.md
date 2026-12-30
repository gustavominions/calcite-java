# Stock chicken dry locomotion and wing emissions

Native basis: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`Mob.register_goals` (ordinary chicken Float/Panic/Breed/Tempt/
FollowParent/Stroll/Look), `Living.travel_in_air`, `Living.emit`,
`Living.check_fall_dy`, and `Mob.chicken_step`.

The former exact dry living carry excluded this already admitted stock
species entirely, even for an unobstructed falling adult. The generic
velocity path moved after gravity and used approximate horizontal drag.
It never owned the native flight distance/next flap clock. The saved
chicken's actual constructor also draws its initial egg countdown
before saved fields are applied; the already supported exact direct or
selected constructor sources provide that body stream.

On a complete witnessed neutral dry sweep, the shared ordinary
Stroll/Look selector now supplies actual path requests on the ground,
including the previously ported retained path lifetime/MoveControl.
The same ten actual held Stroll choices in air normalize the selected
target but refuse navigation before path generation. Only real
projected positive cache hits can cover a path-type neighbor seam.
The body moves with retained snapped motion, then ordinary gravity
and f32 friction/drag; the chicken's later `aiStep` multiplies a
negative airborne Y by 0.6. The wing-speed clamp comes *after* the
movement emission. For emission, preserve full-length f32 flight
accumulation, horizontal step distance, the actual standing block,
and the previous flap speed in the strict next-flap threshold.
An uninterrupted held receipt asks the native standing/FLAP cache
reads, publishes an unheard FLAP with no block state, and preserves
STEP and HIT_GROUND order. Landing resets fall distance without
damaging a chicken. The egg timer decrements in its late ordinary
body turn; a due egg is outside this flight receipt.

This uses the existing admitted adult classic stock saved chicken and
real neutral FULL terrain, no change to who can spawn/own one. No
players, other admitted mobs, unsupported movement geometry/effects,
rain, opaque colliders, active vibration receivers or generic plugin
authority are inferred. No cross-column movement or arbitrary path
recomputation is admitted. The flight/path/voice markers are
constructor-local transient state, not serialized guessed counters.
Failure retires the exact receipt in favor of the existing ordinary
runtime, rather than continuing an uncertain source sequence. Ground
landing on any material outside the actual neutral witness, baby or
rider, egg-drop and other active goals remain separately bounded.

Reproducible native witness:
`java/tools/reference/stock_chicken_travel_fixture.calx` runs
`Mob.loaded`, `Entities.tick_next` and the actual native event/sound
owner. Its 600-row fixture SHA-256 is
`ecb735a9f92a9cbb61df4135d9ba5ec15293fbf45f9b716189add28dfb446d19`.
Six physical routes include rising/falling/free glide with gravity
on/off, horizontal carry, native grounded Stroll path, actual airborne
Stroll start/refusal/stop, three landings, 21 FLAP and two STEP, and a
silent body. One route cold-reconstructs during flight.

`StockChickenTravelOwnerTest` compares both already supported exact
constructor routes against all native raw feet/delta/rotation/fall,
ground, body RNG, goal/target/path cursor, wings clock, egg timer,
ordered sounds and movement events, 1,200 actual physical Anvil body
frames, exact cold reopened bodies and rejected unknown peer overlap.
No broader playability or new recipient capability is claimed.
