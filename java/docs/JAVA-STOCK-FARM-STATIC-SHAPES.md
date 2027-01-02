# ordinary farm static slab and stair terrain

Pinned upstream 0a957126, #1785. The existing retained ordinary farm
path no longer treats a held dry static slab/stair as an unknown
block. Only the native pinned cell-contained dry static slab/stair
class, actual BLOCKED raw path type and legacy solid bit, neutral
movement factors, real pinned half-grid collider boxes and existing
shape outline proof may enter this additional geometry. Waterlogged,
offset, dynamic/contextual, special-factor, unheld or other shapes
remain outside. The per-owner state classification is lazy; ordinary
air and neutral cube paths do not allocate or scan that shape table.

The native LandRandomPos solid-render support test is not a collision
predicate. Native partial slab/stair below a draw rejects stability
even though the walking evaluator may cross that shape. A solid
draw rises out of its approved legacy-solid cells, or rejects for
DefaultRandomPos. The actual neighboring path types, native score
and source attempt order are retained. The ordinary farm A* uses its
existing native movement catalog and WalkNodeEvaluator for exact
static voxel floor levels, ascent, descent and path lifetime. Other
ground navigator owners retain their original geometry gates.

At the real next node, native getGroundY obtains the actual highest
Y of the support's collision boxes (including 0.5 on a bottom
slab), not integer block height. Native MoveControl's separate
current-cell highest-shape jump matters when the ordinary body is
on a stair's low tread. The current held shape is read during the
actual active move request; the retained MOVE_JUMPING operation
still owns subsequent airborne ticks. The shared neutral BodyKinematics
sweep accepts only the complete dry static shape shell, resolves real
step-up/horizontal clip and exact carried velocity, and uses the
actual displacement for motion emissions. Its typed movement
receipt permits only the source-checked static slab/stair support
in the existing STEP, HIT_GROUND and chicken FLAP owner; old
standing/effect equality, audience and receiver guards remain.

This is the current ordinary adult farm, retained still-parent
and previously observed stationary Tempt source lane. The same
already admitted canonical adult sheep/chicken constructor may
prove the existing dry held surrounding shape shell instead of
requiring its nearby terrain to be planar; the sheep's original
grass/dirt feet cut remains. No new species, peer, region holder,
dynamic/partial custom shape, new actor, client synchronization,
unowned growth, terrain callback or arbitrary sheep meal authority.
The older continuous moving-player navigator and separate ground
search owners are not expanded. No whole-server speed claim.

## actual native and cold witness

java/tools/reference/stock_farm_static_shapes_fixture.calx runs
the real pinned Mob.loaded, Seeds.take, Entities.tick_next and
ordinary native goal/navigation/body owners. Sixty-two trajectories,
five adult species and two reconstructible physical shape courses
with bottom, top and double stone slabs, straight and outer-corner
stone stairs, and neutral grass support. 5,968 native rows, SHA-256
d164f8ca25dc0e14a3da9e61eec693a5d287bcee3ee3df3bca39dc89c323f8b2.

StockFarmStaticShapeOwnerTest reconstructs the matching physical FULL
Anvil state cells and compares both actual saved constructor lanes:
9,710 exact accepted physical frames, 1,658 cow, 1,664 mooshroom,
1,838 pig, 2,600 sheep and 1,950 chicken. 532 actual half-block
feet turns, 98 airborne turns, 4,476 retained native path IDs and
node counts with 4,400 actual previous/next pairs. Raw body
positions, deltas, fall, rotations, native body RNG, goal/clock,
path number/cursor, sounds, wool and egg timer, and source-bearing
event state/position/order match. 234 STEP (70 actually on the
slab/stair state), six shaped HIT_GROUND, 12 FLAP and eight EAT
receipts; eight actual mid-route cold constructor reloads. All
twenty-eight withdrawals preserve the original native path-cache
seam refusal, no new holder/event or re-seeded history. Physical
cold entity rows remain exact; separate actual held geometry tests
reject wet slab, unsupported factors, initial collider overlap and
a fence, while proving the real positive dry slab/path case.
Withdrawn suffixes never count as parity.

Regression: 5,338 pig terrace, 7,860 adult farm terrace, 906
retained parent and 2,892 retained Tempt frames, 1,280 original
resident stair frames (320 physical routes), and 240 actual
ordinary neutral path searches all preserve the previous results.
