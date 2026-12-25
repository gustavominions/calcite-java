# Ordinary residual corpse travel on a neutral flat floor

Calx 0a957126, CAL-3051 (#1785), `test/cal_3051.calx::slid`:
a pig at x=15.9, y=-60, z=8.5 with Health=0, OnGround and
Motion=[3,-.1,0] still crosses into chunk 1,0, while its living-only
inside effects no longer read the way along which it travelled.
Vanilla's `LivingEntity.aiStep` stops AI input for the immobile body
and clamps small components, not the body's remaining velocity.
`world/living.calx::travel_in_air` moves before adding gravity,
then multiplies by the f32 ground friction and air drag factors.

The Java resident owner now handles a witnessed narrow stock case
where that normal travel is exact: a default ordinary grounded
terrestrial body, no custom attributes/effects/equipment, no flight
or chicken flutter, downward motion on a full neutral uniform
stone/dirt/bedrock/grass floor, loaded dry air along the entire
sweep and collision shell. Both source and target are checked by
the real stock movement path. On the ground, ordinary restitution
zeros the Y velocity, then gravity -0.08 and float drag 0.98 apply.
The living-only inside walk and thinking are skipped. The separate
native `inside_walk_resolved -> check_fall_dy -> fall_checks` still
resets the pending fall for the witnessed grounded ordinary body;
a corpse cannot suffer a second lethal fall. No body RNG draw runs
for this neutral movement. Its native `HIT_GROUND` game-event
presentation remains outside this slice. The resident is reindexed and both entity columns are dirty
when it crosses the seam. The final death tick still retires the
body before any motion.

This deliberately does **not** implement all dying-body travel, fluid
motion, climbing, per-attribute travel, step-up, riding, obstacles,
or native recent-read-cache/ticket order. A case outside the
witnessed neutral floor keeps the previous Java behavior; no
approximate general corpse movement is silently introduced.

`ResidentCorpseTravelTest` validates the source-derived exact
positions and velocities on actual held stock chunks: pig, cow,
sheep, movement in both directions, small-component clamp, unchanged
body random states, reset fall-distance NBT, physical Anvil column
re-admission, death counter and final death, no extra terrain
loads. A built neighboring obstruction is rejected. This is a
directed owner regression based on the native source contract, not
a new native executable receipt or a claim of complete #1785.
