# Ordinary resident carry above the dry honey top

Native reference: Calx `0a957126`, `src/test/movement.calx:factors`
pins honey's speed factor 0.4f32 and jump factor 0.5f32.
`src/world/body.calx:honey_slide` excludes grounded bodies and any
feet above blockY+0.9375-1e-7. `src/world/living.calx:fall_on`
has a separate honey positive-fall branch (slide sound, event 54,
one-fifth fall damage and possible fall sound). `check_fall_dy`
only applies a block's fallOn with a positive accumulated fall on
ground. This branch must not be inferred from a collision box alone.

The narrow dry floor witness now admits a homogeneous highest honey
layer only with the pinned inset stock collision box
(1/16,0,1/16)-(15/16,15/16,15/16), friction 0.6f32, speed 0.4f32,
jump 0.5f32, and zero bounce/catalog fall reduction. The entire
horizontal and vertical shell remains held and bounded in the
existing admitted owner, all lower admitted rows must be full,
and the actual stock collider must agree with the unclipped X/Z
carry, Y endpoint and ground result. The witnessed feet start
and end at or above the top, even at the seams between the inset
boxes. Consequently this path cannot start a side slide. The
existing zero-input ground/air carry lane does not compute a jump;
that half-strength factor is verified, not applied to residual Y.

A honey proof is flagged to the living owner: refuse it if a
sticky multiplier is pending or if it would land with pre-existing
nonzero fall distance or actual negative Y displacement. The
latter deliberately leaves the honey fallOn sound/event/damage
branch outside this witness. Ground contact with zero fall, grounded
rest, upward departure and airborne movement above the honey
layer can therefore use the exact existing resolved height speed
factor and entry-friction/air-drag sequence without promoting an
unimplemented honey effect. Actual partial landings with no
downward displacement still require zero fall. No side wall,
mixed or stacked partial row, water, custom shapes, Soul Speed,
modified attributes, AI jumping, general collision or movement
emission counters/events are certified.

`ResidentFloorCarryTest` adds seven trajectories (25 turns), one
actual reopen and six negative scenes to the earlier floor
suite. It checks the stock inset box and source factors,
horizontal seam crossing, zero-distance grounded contacts, rest
and upward departure, all four species, NoGravity and both sides
of the precise postmove speed boundary. Physical entity Anvil
rows and live Pos/Motion, ground, fall and health agree bitwise
with the independently derived scalar formula. Negative controls
include positive prior fall at the top, actual downward landing
with zero or positive prior fall, mixed row, adjacent water
at a zero-fall landing, and a live pending web multiplier on
transitioning to a honey floor above its top. They preserve the
previous fallback.

This is a bounded top-travel/fall-state receipt, not a honey
slide or positive-fall implementation, fresh native binary,
performance or full multiplayer parity claim.
