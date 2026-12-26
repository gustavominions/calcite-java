# Ordinary dry airborne corpse carry (CAL-3051)

Native reference Calx `0a957126`, CAL-3051/#1785,
`src/world/living.calx:ai_start_as`, `ai_rest`, `travel_in_air`,
`check_fall_dy`, `fall_checks`; `src/world/mob.calx:tick_rest`,
`inside_walk`, `inside_walk_resolved`; `src/world/body.calx:
gravity_now`, `accumulate_fall`, `collide_move`, `reset_on_way`.

The established neutral grounded corpse slide turns remain
unchanged. The living immobile AI gate clears movement inputs
and clamps components under 0.003, but an ordinary mob not
flagged NoAI still travels. Its carried move precedes effective
gravity and the f32-computed drag. The corpse's `inside_walk`
collects no living inside contacts (CAL-3051), yet the separate
`check_fall_dy` still accumulates actual downward movement
with the default dry fall multiplier and settles a landing.
For a long dead-body move, `reset_on_way` can reset fall along
the movement ray; the witnessed stock air/neutral surface case
contains no such resetting contact.

Extend the owner to zero-input adult cow, pig, sheep and
mooshroom in the already-held/opaque-free dry shell and local
separation proof, with no flight, NoAI, custom attributes,
effects, gear, riding, sticky multiplier, burning or altered
ordinary lifecycle. In stock air and neutral floor geometry,
the actual collider must agree with the snapped request,
endpoint and ground result. Horizontal drag uses friction from
the entry ground state; Y gravity is added after any neutral
restitution, including gravity=0 for NoGravity. A nonlanding
move retains or increases the saved fall distance from the
actual displacement without the living inside walker. A
zero-fall contact settles it; a new landing with prior positive
fall or actual descent deliberately stays outside this slice
because fallOn dust, sound and game-event presentation is not
fully wired for that branch. No block resetting effect, fluid,
sticky/partial floor, AI, pushes or new owner admission is
claimed. The final death turn still removes the body before
movement.

`ResidentAirborneCorpseTest` drives ten trajectories, 35
physical turns with all four species, signed snap boundaries,
gravity and NoGravity, long air motion with pending fall,
near-floor exact touch, grounded departure/zero-fall contact,
a held-column seam and two cold reopens. Raw X/Y/Z position
and velocity, fall distance, ground state, death age and health
are checked in memory and physical entity Anvil; the previous
source row is absent after a seam transfer. Seed-backed body
RNG state is unchanged on these turns. Eight controls retain
the former behavior for positive-fall landing, unavailable
owner shell, NoAI, attributes, opaque boat, web, water and the
last death turn. The previous source freezes the first body
at X=8.5 instead of 8.9.

This is bounded source-derived Java behavior, not a fresh
native binary, native UNKNOWN request order, complete
positive-fall event owner, performance or multiplayer claim.
