# ordinary stock path jump

For the existing continuous saved adult Cow/Mooshroom TemptGoal owner,
port native MoveControl's retained MOVE_JUMPING, JumpControl's request,
Living.ai_start_as/ai_rest_with (delay), jump_from_ground, and neutral
travel over a physically held full-cube terrain shell. Navigation.set_wanted
does not replace MOVE_JUMPING; it retains the current direction until the
grounded control pass. BodyKinematics supplies the actual resolved move,
collision restitution (including signed zero), support and movement
emission distance. Apply native gravity/air drag after restitution, and
accumulate fall from the actual positional Y displacement.

No new entity admission, custom attribute, world-border, player collision,
partial-shape, fluid, hazard, initial clipping, long fall, cross-column
or connected-peer jump receipt. The added jump and mixed full-cube
terrain owner requires the existing headless audience guard, real held
neutral full-cube shell, path fence, collider isolation, existing STEP /
HIT_GROUND authority and a safe fall (at most three blocks). The earlier
flat lane retains its existing guards. An unsupported midair cold body
retains its ordinary save without inventing a Navigation/MoveControl/RNG
history. No client synchronization or generic path-finding parity claim.

## native witness

`java/tools/reference/stock_ground_jump_fixture.calx` uses actual
Mob.loaded, Seeds.take, and Entities.tick_next in the pinned Calx source,
against a neutral one-block stone ledge, with an ordinary wheat holder.
Twelve 44-turn routes: two species, two saved constructor IDs and three
target histories (straight approach, oblique approach and cold/reverse).
The 528 native rows (SHA-256 0496b88f00d6d96f884e08d886c180b614cef5aa6c7fc34b7f51a832c6c9910f) include:
- exact f64 position, velocity, fall distance; f32 yaw, pitch, head yaw;
- ground, native body RNG, no-action time, Tempt target, path index/count;
- STEP/HIT_GROUND posts in the native order and sound IDs/volume/pitch.

The Java test installs the ledge in physical FULL Anvil terrain, runs
both existing direct/selected saved constructor paths, flushes and reads
each actual entity sidecar: 1,056 frames, exact physical cold continuations
and final reopen. Midair cold reopen deliberately has no native movement
receipt. All movement, support and game event IDs/positions are verified;
no terrain mutation or new holder is permitted.
