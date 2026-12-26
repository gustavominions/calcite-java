# Ordinary resident carry over dry soul sand

Native reference: Calx `0a957126`, `src/test/movement.calx:factors`
asserts soul sand's stock speed factor is 0.4f32.
`src/test/cal_1444.calx` records feet at -60.125 over a soul-sand
block at -61, matching its stock full-footprint collision top of 14/16.
`src/world/body.calx:slow_by_block`, `block_speed_factor`,
`speed_factor_at` and `on_pos_of` specify the ordering and the
default below-feet offset of 0.500001f32. The pinned entity attribute
tables in `src/world/entity_facts.calx` give cow (30), mooshroom
(89), pig (103) and sheep (116) default movement_efficiency=0,
bounciness=0, friction/air-drag modifiers=1 and gravity=0.08
(attribute IDs 25, 9, 17, 0, 18 respectively). No equipment,
attribute overrides, effects or movement input enter this witness.

The actual collision proof now permits a top, homogeneous soul-sand
layer, with exact stock box (0,0,0)-(1,.875,1), friction=.6f32,
speed=.4f32, unit jump and zero bounce/fall reduction. All lower
admitted layers must remain full-height, and the entire enlarged
sweep, stock catalog, held owner, border, height, actual collider
and existing lifecycle/isolation guards remain. A grounded entry
must match the supported top; landing clips to that top, while an
exact touch does not set grounded.

The returned dry floor proof carries two distinct factors: entry
support friction and **resolved-position** block speed. The stock
speed factor first checks the cell containing the resolved feet,
falling back for unit speed to the cell at the 0.500001f32 offset
below them. Since the complete horizontal shell is homogeneous,
the choice of support X/Z cannot change that factor. It can still
slow an airborne body just above soul sand but not above the offset
boundary. With the four admitted adults' zero movement efficiency,
the effective speed is the stock f32 value promoted to f64. Multiply
the carried X and Z by that speed before multiplying by the f32
entry-friction/air-drag product promoted to f64. Do not reassociate
those products or apply the slow factor to the request or vertical
gravity. Neutral, packed/blue-ice and all previous paths retain their
unit speed.

`ResidentFloorCarryTest` adds eight real held soul-sand trajectories
(32 turns), an actual reopen and four controls to the neutral and
ice trajectories. It independently checks the pinned stock shape
and factors and compares raw Pos/Motion, fall, ground and health
in memory and physical entity Anvil. The trajectories cover all four
species, exact lower-top touch, clipped landing, departure, landing
fall damage, NoGravity, an airborne crossing and both sides of the
precise 0.500001f32 boundary. Explicit attributes, mixed top row,
nearby water and stacked non-full soul-sand layers preserve the
previous fallback. No honey slide/rebound, water bubble, Soul Speed,
movement efficiency modifiers, irregular/step-up geometry, peer
pushes, footstep event/counter or complete AI parity is implied.

This receipt establishes the bounded Java movement/fall state from
the source formulas and physical world fixtures; no fresh native
binary or performance/multiplayer claim is made.
