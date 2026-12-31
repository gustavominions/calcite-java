# Shared ordinary farm Stroll from dry flight to walking

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
the actual cow, mooshroom and pig ordinary registered goals,
`GroundPathNavigation`, `MoveControl`, `Living.travel_in_air`,
`Living.emit` and `Living.check_fall_dy`.

The formerly pig-only exact Stroll owner required a permanently
grounded, negative-Y, zero-fall body. The active cow/mooshroom owner
reserved its exact constructor for Tempt; without a player it lost that
receipt. The older dry-air selector admitted only vertical, near-zero,
NoGravity travel. Use the same real private ordinary Stroll/Look
selector and retained body/control stream for all three already
admitted adult species, including actual horizontal/vertical carry
with gravity on/off and the transition to a neutral non-damaging
landing. The existing seeded cow Tempt route still owns the initial
turn when a tempting player roster is present. Its untouched voice
stream transfers to the common Stroll owner on the first
headless/no-player turn or the separately proved
[ordinary stationary observer lane](JAVA-STOCK-FARM-PLAYER-LOOK.md);
it cannot restart a partially simulated Tempt sequence.

The native ground path is created from the actual normalized ten
choices, with stock speed base `f64(0.2f32)` for cow/mooshroom or
0.25 for pig. Airborne native target normalization deliberately
creates no path. Retained source Stroll start/stop continues even
when the actual path was refused in dry flight. Preserve the exact
body motion before gravity, horizontal and vertical f32 drag,
fall accumulation, relative look, path timeout and f32 horizontal
step distance. An actual neutral landing emits HIT_GROUND after
STEP if both occur, and the no-gravity exact-touch ground transition
is not kept artificially sticky.

The existing chicken now shares the same held ten-choice read
receipt, not a species-specific path selector. No sheep EatBlock
priority change, wing/egg change, guest/plugin authority, new stock
admission, arbitrary collision geometry, shallow water, unknown
peer, late fall damage, arbitrary path recompute or cross-column
movement is inferred. Native raw path-type cache uncertainty at an
actual selected corner still withdraws the private stream instead
of guessing which probes occurred. Every existing held/fence/peer
guard remains.

Native fixture:
`java/tools/reference/stock_farm_travel_fixture.calx` runs actual
`Mob.loaded`, `Entities.tick_next`, native selector/path/body and
event/sound owner. 2,100 rows over 21 routes, SHA-256
`84b6b8aaaf08358366ff5c428befd0d0e7cb599e3bd550e13c1caf17dd90ef9d`.
The physical Java test uses both existing direct and selected seed
sources and compares 4,026 native frames (2,013 admitted source
rows): raw feet/delta/rotation/fall, grounded, body RNG, idle,
absolute Stroll target/state and path cursor/count, the source
movement-speed base, native ordered game events, sound records,
physical saves and cold live bodies. There are 36 starts/stops,
24 actual airborne starts with path refusal, 12 created walking
paths, 24 HIT_GROUND and 12 STEP events across the two constructor
routes. Separate native corner routes verify six actual guard
withdrawals at the unsupported source turn, with saved bodies
retained and no holder or event invented. An actual second body
also withdraws the single-body scope.
