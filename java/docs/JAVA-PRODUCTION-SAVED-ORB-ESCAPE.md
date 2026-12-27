# Native ordinary saved experience-orb closest-space

`world/experience_orb.calx::tick_start/tick_rest` is **not** the loose-item
escape path. `tick_start` tests the existing body against block shapes and
hard colliders; gravity is suppressed where the body already collides.
After merging and following, only where there is no followed player and
the original **and** velocity-translated boxes collide does it call
`world/body.calx::closest_space`, draw a private body float and mark
`needs_sync`. N/S/W/E/UP is the native tie order, with UP the all-full
fallback. The resulting selected signed f32 .1–.3 axis replaces the
component, the others multiply by .75. Unlike `ItemEntity.tick_moving`,
the orb **does not** enter no-physics mode. The resulting motion flows
through normal body clipping, fall and support, then the f32 .98 drag.

The existing vanilla-only ordinary factory's canonical saved orb already
retains its `Body.made` seed after the constructor UUID draws. A separately
owned escape receipt is now active only for an initially colliding,
ungrounded canonical physical saved orb. The real FULL terrain and entity
owner authorizes an inert local shell of air and stock stone/dirt/bedrock/
nonsnowy grass, bounded motion, no border/registered/retained player,
other live mob/item/projectile, nearby merging orb, opaque hard collider,
or pending edits. Both genuine native collision probes are made before
consuming randomness. The closest-space selector is shared with the
already-proven item lane; normal `ExperienceOrb.tick` body resolution is
not bypassed. A clear target, air exit, grounded turn, uncertain geometry,
merge or pickup retires the escape receipt for the live instance. An
ordinary air-only orb still exposes its prior constructor observation but
never activates this movement lane later. A cold physical admission has
its own fresh receipt; the existing strict canonical signed-zero/invalid
saved-root rules remain unchanged. The all-body test fixture and fresh
XP awards, general following, hazard/private burn RNG and replay paths
are not enabled by this change.

`OnlineSavedOrbEscapeTest` uses the actual stock OnlineWorldFactory with
pinned official assets and real saved terrain/entity Anvil files. Nine
ordered saved roots exercise six neutral embedded trajectories, the
native five directions and ties/all-blocked, gravity/NoGravity, 14 exact
position/velocity/ground/fall/age and private-stream turns, including
two ordinary clipped moves (not item no-physics movement) and two actual
post-cold exact escapes with newly reserved constructor seeds. The test
independently reconstructs full single-cube axis clipping, source f32
speed/drag arithmetic and the private continuation using `java.util.Random`.
It verifies 18 ordered constructor reservations over original and cold
admission, no additional constructor draw during movement, an actual
clear requested endpoint moves without an escape draw, nearby water
retires the draw authority, noncanonical saved roots retain the prior
lane, the signed-zero cold refusal is respected, fresh awards remain
legacy and the actual recording factory remains unseeded.

The physical fixture is source-derived, not a newly compiled native
full-server session. Existing exact historical native orb and item body
constructor witnesses, established tracker/follower and saved motion
fixtures are retained. No general CSP, hazard, packet or entity replay
parity is claimed.
