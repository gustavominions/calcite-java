# ordinary player held air travel

Calx source: `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`server/network.calx` player_own_tick, fill_body_of, body_of, body_back,
player_travel_and_steps, handle_player_stepped, player_inside, moved_from,
do_tick; `world/living.calx` travel_in_air/move_self/check_fall_along.

The ordinary client-controlled player also travels on the native server.
This does not accept a new client movement: the server temporarily moves
the borrowed Living body, publishes the current source view, finishes
its steps/inside reads, then snaps its feet back to its first-good position.
Its resulting velocity and collision state are retained; its own native
server leg is not a client fall, movement packet, teleport or impulse.

The Java live prepared world now invokes this actual owner through its
existing environment tick for one coherent stock subset. `StockPlayerTravel`
requires the real single registered player, current same-column ticket
owner and complete block-ticking FULL neighborhood. The signed vertical
sweep including the collision/inside/actor skirt must be held dry air
inside the same source column and border. There must be no other live
stock body or opaque held collider in the relevant owner, no equipment
or carried items, unknown attributes, effects, water/lava, rain, freeze,
positive fire, pending movement leg, stale view, managed lease, shift,
rider or impulse. The production hook also requires stable passive stock
world data and refuses a watched movement callback. Unknown prior inside
effects retire that dry witness rather than rearming an unproved stuck
body. Ground travel, positive contacts and client-plus-server compound
legs are left to further source owners.

The actual `AuthoritativeMovement` collision owner computes a checked
zero-input vertical movement receipt. It must still own the same real
body/profile before body_back; the pending one-use sticky multiplier
cannot be consumed. The f32 drag and f64 gravity are the native
travel_in_air order. The loan transfers its real motion state and keeps
the same client movement counters, known movement, facing, first/last
good and teleport state. For nonzero movement the owner updates the
actual ticket-local position and resident/orb view before inside reads;
the return updates those same views after restoring feet. There is no
second acceptedMove or accumulated fall from this leg. A thrown view
callback returns the body once with the already accepted velocity.

The physical all-air shell guarantees no step, sound/game event,
pickup, freezing, body fall-reset or actor receiver between these cuts;
all other paths retain their old independent environment behavior. A
same-column native FULL read receipt is consumed before publishing the
body, and the existing exact inside read plan is consumed separately.
Neither arbitrary motion, unheld traversal, a new ticket, network auth,
packet validation, teleport acceptance nor parallel actor mutation is
provided. This is a narrow non-flat player lifecycle prerequisite, not
whole-server playability or an optimization claim.

## actual native and physical proof

`java/tools/reference/stock_player_air_travel.calx` uses the real
Living.player_body, Attributes.of_type/refresh_body, fire_tick, travel,
step_on_block_fast, final_moves, inside_told and check_fall_along. Native
client-owned fall remains 3.25 and its body RNG/sound/event lists remain
unchanged. It replays the explicit Network.do_tick snap in 12 signed
initial-velocity profiles, two signed local columns, three consecutive
turns. The native binary compiled with ff3db0fa at the source commit
above yields 72 checked-in rows with SHA-256
`4a98c4d09ce0a8b8e438f3526318b8002ab8e4c105e646b56375fca29dd739af`.
Reproduce from a pinned checkout using its normal source import roots
and the fixture under src/test with the matching Calx compiler.

StockPlayerAirTravelTest compares every raw f64 movement/velocity/fall
bit, fire, collision flags, source cache slot and UNKNOWN order against
these native rows. The actual Java live environment consumes the loan,
with 128 real moved/snap view publications against the held player ticket
owner and 72 UNKNOWN tickets issued then physically expired. Every
result is written to a real named-root player file and cold read with
the existing stock motion/vitals source (the ordinary full authenticated
join teleport itself is outside this fixture). Adjacent physical Anvil
terrain bytes and actual load count stay unchanged. Nine controls cover
the signed-column boundary, blocked shell, horizontal motion, ground,
custom attributes, equipment, other player, rain and view interruption.

Eleven focused suites passed: StockPlayerAirTravelTest,
StockQuietPlayerRainTest (96 rows/160 UNKNOWN), StockQuietPlayerPowderTest
(422 cold saves/774 packet comparisons), StockQuietPlayerThawTest
(888 rows), StockPlayerFallOnWayTest (56 actual accepted descent phases),
StockPlayerStuckMoveTest (192 exact proposals, 184 accepted/8 rejected),
LivePlayerFallAdvancementTest, PlayerPortalTravelTest,
AuthoritativeMovementTest, PlayMotionBindingTest and BodyKinematicsTest.
The existing fall test was run after supplying its required pinned
surface and feature assets.
