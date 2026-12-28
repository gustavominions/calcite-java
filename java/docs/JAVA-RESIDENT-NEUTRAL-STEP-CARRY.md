# Ordinary resident movement over stock slabs

The dry ordinary adult movement owner previously accepted flat neutral
floors and airborne full cubes, but a half block in the held sweep fell
through to the approximate legacy horizontal carry (no native step).
Connect the existing native `BodyKinematics.resolve` collision and
`step_up` algorithm to the actual resident path, with the stock .6f32
step-height attribute (cow, mooshroom, pig and sheep, all unmodified in
`world/entity_facts.calx` at 0a957126).

The bounded terrain proof checks the full held dry sweep and margin, including
step reach and support. It accepts air, ordinary neutral full cubes and exact
pinned dry slab shapes (bottom, top, or double), all with default movement
factors. The existing hard-collider/peer, border, ordinary lifecycle,
zero-input, isolation and no-sticky gates remain; initial deep overlap,
fluid, special factors and absent columns fail closed. This path does not
expand the tile owner or add loading tickets. It is only the neutral
shape lane, not arbitrary dynamic collisions or active navigation.

The source collision order, sorted unique f32 step heights and choice of the
first improving horizontal displacement are already shared by
`BodyKinematics.resolve`; use it directly in the actual held terrain owner.
The vertical displacement is relative to the body before grounding, and
neutral signed-zero restitution precedes gravity and the f32 drag sampled
with the entry ground flag. The existing living fall/contact owner then sees
the accepted displacement. A one-block height or limited headroom does not
imply a successful step.

`ResidentStepCarryTest` drives 15 native-source cases through the actual
physical resident Anvil owner, with all four adult species, signed axes,
grounded, landing and zero-Y entries, gravity/no-gravity, successive half
steps, top slab and low ceiling obstruction. The independent literal
analytic expectations cover 33 physical body turns with cold reopens;
waterlogged slab, special movement factor, unheld column and initial deep
overlap refuse the witness. Existing `ResidentFloorCarryTest` and
`ResidentNeutralCollisionCarryTest` pass with their 112 and 440 physical
body turns. This is not a fresh native executable receipt, full
CAL-3051/CAL-3242 port, movement emission sound or performance claim.
