# Ordinary resident carry on packed ice and blue ice

Native reference: Calx `0a957126`, `src/test/movement.calx:factors`
asserts packed ice's friction is 0.98f32 and blue ice's is 0.989f32.
`src/world/movement.calx:friction_of` takes the stock block value
unless a custom state overrides it; `src/world/living.calx:travel_in_air`
reads it through `counted_ground` and `on_pos` on grounded entry.
The subsequent horizontal scalar multiply is still a product of
two f32 factors promoted to f64. These stock stable full blocks
have no custom block count, brittle-ice step, slime rebound or
non-unit horizontal speed factor.

The dry floor carry proof now returns its independently witnessed
support friction along with the collision result, rather than assuming
0.6. Packed and blue ice may be the top complete row of that proof only
when all the existing held stock geometry, uniform support, owner,
border/height, default-living/no-input and actual-collider checks still
hold. Their catalog factors must equal the pinned friction with unit
speed/jump and zero bounce/fall reduction. Lower complete supported
rows may use a different admitted material: the top supporting layer's
friction is returned. The old neutral-only optional world interface
remains neutral; stock carry uses the typed result.

The living owner uses modified friction of that support only if
on_ground was true **before** moving, retaining air friction on an
airborne landing and the old ground friction on departure. Ground
clearance, unclipped horizontal carry, clipped vertical restitution,
default or zero gravity and fall settlement use the existing witnessed
path. Friction variants do not enable steering: nonzero horizontal
carry still excludes peers and pending sticky state, and all existing
resident/lifecycle/terrain refusals remain unchanged. Meltable ordinary
ice, mixed ice rows, slime, honey, thin/special shapes and custom blocks
are not promoted. Full step sound/events and counters, melting,
general AI, and gameplay outside the bounded carry remain separate.

`ResidentFloorCarryTest` checks both pinned catalog factors using
independent native constants, and adds five physical held-floor
scenarios (23 turns) to the seven neutral-floor ones. Packed-ice and
blue-ice surfaces lie over a different stone row; exact f64 Motion/Pos,
ground, fall and health are checked in memory and physical entity Anvil
for all four species, grounding, landing/touch, upward departure,
NoGravity and a new reopen. Two new refused physical witnesses
(meltable ordinary ice and a mixed packed/blue row) leave the legacy
path unmodified. This is not a fresh native binary witness, speed
measurement or full multiplayer parity.
