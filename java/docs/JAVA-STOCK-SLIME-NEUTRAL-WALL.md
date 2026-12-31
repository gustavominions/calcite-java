# ordinary active slime wall, corner and ledge movement

Pinned Calx `0a957126`, #1785. The active saved stock slime
previously required a neutral flat floor/air corridor or the
configured flat-roof witness. Full-cube side walls entering the
actual sweep could retire a live stock cube before its native
collision, and its flat-only travel step retained the requested
horizontal velocity and emission distance.

The same ordinary living collider used by the held animal
movement owner now resolves the cube's scalar mixed neutral
full-cube sweep: the native `Body.collide_move`, .6f32 step
height, Y then larger horizontal axis, native horizontal hit
epsilon and signed neutral restitution. Mixed means only actual
held air and pinned inert full stone/dirt/bedrock/plain grass;
partial shapes, fluids, custom colliders, initially overlapping
solids, missing holders, non-unit factors and unknown sides
remain excluded. The existing shape, fluid, owner-shell, actual
destination and body isolation proofs still apply. This route
is headless, one existing ordinary active alive cube in the
current resident roster, no players, with the same single seeded
stock saved-root requirements and ordinary positive health.
The unchanged old stock geometry predicate remains the basis
for groups, contact attacks, children and death. No new species,
attribute, damage, plugin, cross-region or ticket authority.

Native `Living.emit` uses `Moved.mx/mz`, not the requested
velocity or a possibly rounded subtraction of endpoints, for
the f32 horizontal movement distance. The mixed geometry route
retains that displacement directly and uses the actual reflected
signed-zero X/Z from the collider in `travel_in_air`'s f32 drag.
The jump, reduced/full selector cadence, ambient and cube-landing
draws, cooldown and public STEP/squish sounds retain the native
order. The native landing particles are client-only and their
existing two random draws per particle are preserved. The actual
STEP and HIT_GROUND receipt path has the real source UUID, support
and origin, and both events on one turn preserve native order.
The new scalar route must settle its actual held read/event
witness before committing movement or RNG, and never also
claims the configured pure-flat fast receipt.

## native and actual Java physical gate

The reference `java/tools/reference/stock_slime_neutral_wall_fixture.calx`
uses real native `Mob.loaded`, `Entities.tick_next` and the
scalar living/body movement owner, with the stock neutral
collision states on its level adapter. Native compiler
`d41d6e119a66983359184bdde464281da7c4debb`, release x86-64-v3.
Source SHA (living, body):
`711d7867c02c98924916701298ce252a44eaf255e5c747164d1ff368a049bdd2`,
`c8fa131fb9706a16ba07f4daa59a598940a16659c60b8d9724f4fa6f64106be2`.

24 native trajectories: east and west full-height walls, two-wall
corner, one-block raised neutral terrain, three body sizes and
two independent constructor streams. **636 physical actual Java
FULL/Anvil turns** match exact native f64 position, velocity,
fall, raw body RNG, rotation, ground and saved cube landing
state. 89 native side-hit turns include **79 negative-zero
horizontal velocity components**. 37 STEP and 42 HIT_GROUND
receipts match the actual native events; the exact native sound
names, f32 volume/pitch and f64 origins are also checked. All
24 saved entity roots cold reopen in the same ordinary owner.
24 physical cobweb changes retire the lane without a guessed
new movement. Every accepted actual turn keeps the existing
holder demand. Source fixture has 672 rows; two large-body
raised-terrain routes reach the unsupported foot-column emission
boundary at turn 11 and are explicitly retired with unchanged
body, no extra sound/event. Their remaining source rows are not
counted as accepted Java parity.

`stock-slime-neutral-wall-source.tsv` SHA-256:
`b292c5d4735eaf67f53481f02044a1d5a8327b3b6fae66e26079f60620a0199b`.
Reproduce: copy the fixture into the pinned native `src/test/`
under its name, build release x86-64-v3, execute
`mode size seed 28` for modes 0..3, sizes 1,2,4 and seeds
155,901 in lexical order. The Java actual
`StockSlimeNeutralWallOwnerTest` is the physical gate.
This fixture is a direct native entity/collision adapter, not
a native-server global ChunkReads trace benchmark. The Java
new route uses the existing actual held native read-plan gate.
Native full mixed-peer terrain, active target pursuit at the
new scalar wall, actual overlap, cross-column support emission,
other shape/material and broader entity source owners remain
separate. No whole-server parity or performance claim.
