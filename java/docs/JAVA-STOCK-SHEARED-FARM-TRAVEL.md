# Actual sheep EatBlock and Stroll on the shared dry farm body

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
the ordinary sheep registrations in `Mob.register_goals`,
`Mob.eat_goal`, `Mob.ate`, `Mob.best_place/walk_target_value`,
`GroundPathNavigation`, `Living.travel_in_air`, `Living.emit`.
The previous sheep exact selector stopped at any possible Stroll
instead of claiming a world/path search it did not own.

The same full selector pass now consumes the shared body's actual
ambient draw and higher-priority EatBlock's 1-in-500 draw before
lower Stroll/Look. An actual successful food check starts the
20-step clock, interrupts a current Stroll/LookAround, stops the
actual Navigation owner, and blocks lower canUse draws. After the
native half-rate meal, regrowth and level griefing still follow
the actual stock rules. The shared ordinary farm control and real
physical body now cover both these goals in the same lifetime:
neutral flight/landing, real grounded Stroll path, residual horizontal
carry when EatBlock starts, and the checked mixed grass/dirt floor
after a genuine graze. The eating event's world read and position
are those of the source's pre-travel goal, before later STEP or
HIT_GROUND. The terrain mutation and event are published only for
a completed held candidate. The older specialized stationary
plant/stone-floor sheep owner is unchanged.

Also correct the common source Stroll ranking: grass gets 10 for
ordinary animals but mooshroom prefers mycelium, not grass. On its
already admitted grass cut it ranks by the actual held level magic
light, curved by the native f32 formula and current darkening/ambient
owner. The actual sheep's newly dirt cell uses the same light
cost. The ten observed choices retain first-highest ties, source
reads and the existing exact-cache seam gate. Mycelium geometry,
partial/path-unknown terrain, arbitrary receiver authority, new
entity admission, unknown peers, player/feeding/breeding, arbitrary
path recompute, harmful falls and cross-column transfer stay outside
this receipt.

Native fixture `java/tools/reference/stock_sheep_travel_fixture.calx`
runs actual `Mob.loaded`, `Entities.tick_next`, the registered goal
selector/body and actual native event owner. Its 1,276 raw rows have
SHA-256 `2856e5860dc9fd9191fc08fe2a6a46491a66037c77dbeaa68c2af0486de13184`.
For the same actual mooshroom body/seed 4462, uniform native light
chooses (6.5,64,12.5), while the gradient chooses (7.5,64,9.5).
Java installs and reads the real physical saved sky-light nibbles,
not a synthetic score injected into the goal, and verifies both
complete native path/body histories.

`StockSheepTravelOwnerTest` compares both existing direct and selected
constructor sources: 2,378 physical accepted frames (1,189 native
source rows), 10 EatBlock starts/meals, four actual Stroll
preemptions, eight real grass-to-dirt edits, 16 Stroll starts,
14 created grounded paths, 20 STEP, four HIT_GROUND, 10 pre-travel
EAT and 30 sound records. Raw pose/delta/fall/ground, body RNG,
source movement speed, target/path cursor, actual goal state,
wool, publication order and source coordinates are exact. Two
source cold reconstructions and final physical live reopens
preserve entity and terrain. The actual sheep512 corner candidate
at turn 34 remains an explicit two-route withdrawal: no invented
cache/path, event, new holder or terrain change; the ordinary
physical row is retained.
