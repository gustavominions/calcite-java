# Ordinary resident zero-input horizontal carry on neutral floor

Native reference: Calx `0a957126`, `src/world/living.calx`:
`ai_start_as`, `travel_in_air`, `move_relative_by`, `move_self`,
`step_on_block_fast`, `check_fall_dy`, and `modified_friction`;
`src/world/body.calx`: `on_pos`, `collide_move`, `bounce_after`,
`restitute`, `slow_by_block`.

The existing no-input adult vertical floor proof and isolated
three-dimensional stock-air proof did not handle nonzero horizontal
carry near/on a neutral floor. The native movement uses the snapped
carry, clips the vertical request against the floor, preserves the
unclipped horizontal request and then runs gravity and drag. A neutral
floor has default block friction 0.6f32, unit speed factor and zero
rebound. The friction term in the horizontal drag is computed from
the **entry** ground state, before moving:

    f = on_ground_before_move ? modified_friction(0.6f32, 1.0f32) : 1.0f32
    across = f64(f * modified_friction(0.91f32, 1.0f32))
    up     = f64(modified_friction(0.98f32, 1.0f32))

In particular, landing from air still uses f=1.0 that turn; the
ground multiplier applies the next turn. A departure from grounded
motion applies it once even if the body leaves the ground. Exact touch
without clipping is not grounded, and an owned horizontal move with
zero Y request can clear a saved grounded state. The vertical carry
after a clipped neutral landing is zero before subtracting default
gravity (or zero gravity for NoGravity); unmodified Y uses the
snapped request. The existing living fall owner handles accumulation,
landing and damage.

Extend the actual stock floor witness to check the entire enlarged
horizontal and vertical sweep, with the same neutral uniform full
rows, held column/margin, bounds and border proof as before. Validate
the stock collider's X/Z carry and X/Y/Z endpoint and ground flag;
do not assume a clear endpoint proves the sweep. For nonzero
horizontal carry retain the isolated resident/nearby-player, pending
stuck, simple adult lifecycle, default attributes, and zero AI-input
guards. No fluid, step-up, rebound, partial floor, mixed or custom
state is admitted. This is a movement/fall state receipt; complete
movement emission counters, footstep events/sounds, dynamic block
step effects, collision pushing, and NPC goal parity remain separate.

`ResidentFloorCarryTest` drives seven trajectories (32 turns) across
the four supported species and neutral floor states, with raw X/Y/Z
position and motion, ground, fall distance and health in memory and
physical entity Anvil. It covers ground entry, exact touch, actual
landing, raised departure, threshold snap, neutral fall damage,
NoGravity, and a real reopen. Seven refused witnesses preserve the
previous behavior: partial or slime floor, owner edge, ceiling,
fluid, explicit attribute record and second resident. The previous
Java owner fails the first native horizontal position (8.7 vs 8.9).

No fresh native binary, general floor/AI, performance, or official
multiplayer parity is implied.
