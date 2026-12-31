# ordinary adult farm LookAtPlayer with independent Stroll

Pinned Calx `0a957126`, actual stock `Mob.registerGoals`,
`look_at_goal`, `nearest_player`, `Goal.Stroll`,
`Goal.LookAround` and `GroundPathNavigation`.

An already admitted ordinary grounded adult cow, pig or mooshroom
can retain the exact native private Stroll/Look stream with a single
continuously present, stationary, non-tempting ordinary player
snapshot. Previously that exact stream required an empty roster
and consumed the LookAtPlayer trial without a candidate. The actual
native .02f trial selects the same current player up to six blocks
from the feet, using the real held sight read, and its START draws
the reduced delay from 40 + nextInt(40). The active LOOK-only goal
ticks on full selector passes, issues the true player eyes to
LookControl, and retains the same player object and lifetime
without repeating the chance or can-use sight query. It can
preempt lower LookAround and coexist with independent Stroll MOVE.
The earlier headless empty-roster RNG order is unchanged.

The existing adult cow/mooshroom reserved Tempt stream is transferred
only on the first untouched constructor turn after the actual roster
has been checked. A private observer incarnation witness survives
routine follower-map clears but not actual withdrawal or re-enrolment,
even if the UUID and entity ID are reused between mob turns. The
existing ordinary standings, dry held path/geometry, effective
audience, collision, body and receiver gates remain. Moving, multiple
or uncertain observers, real registered client audiences,
young/wet/airborne bodies and other resident species are not included.
A same-player held-item transition now has its own separately proved
[Tempt/Stroll owner](JAVA-STOCK-FARM-TEMPT-TRANSITION.md).
Neither a new subscriber/player/holder nor a new terrain mutation is
introduced.

## actual native physical proof

`java/tools/reference/stock_farm_player_look_fixture.calx` uses
the real Calx `Mob.loaded`, selected `Seeds.take`,
`Entities.tick_next`, actual player Follower, native selector,
path, movement, sound and STEP event owners. Native compiler
`d41d6e119a66983359184bdde464281da7c4debb`, release x86-64-v3.
There are 18 trajectories and 1,530 native source rows with
both entity-ID parities, an actual stone occlusion and an actual
cold mob refresh during active gaze. Both actual existing Java
constructor seed routes drive the admitted held FULL/Anvil owner.

**3,060 exact accepted physical frames**, 36 gaze starts,
18 stops, 1,162 active gaze frames, 456 concurrent Stroll frames,
18 lower random-look preemptions, 44 source-bearing STEP posts,
42 cold physical reopens and 24 actual same-player identity
re-enrolment refusals between entity turns, with no peer/path
withdrawal on these selected physical routes. The actual occluded
routes have no gaze acquisition. Raw feet/velocity/fall, body/head
rotation, grounded, seeded body stream, no-action clock,
native gaze target/remaining and random-look relative vector,
independent Stroll target/state/path cursor/count, exact sound
identity/volume/pitch and source-bearing event receipts compare.
The saved body position, motion, rotation and fall are checked
against actual physical Anvil bytes and cold live reopens; held
columns remain unchanged.

Native TSV SHA-256
`9478bc4fe39c4bd2ed558ad9a143d6c9af19edb4dcf9a4832547e58d4b3de66c`.
To reproduce, copy the fixture into pinned native `src/test/`
under its name, build release x86-64-v3 with the pinned compiler,
and emit `species mode id seed 85` for each species 0..2
(cow, pig, mooshroom) with the following mode/id/seed order:
`0 1 1830`, `0 1 1833`, `0 2 1805`, `0 2 1810`,
`1 2 1810`, `2 1 1814`. The Java
`StockFarmPlayerLookOwnerTest` drives actual held terrain,
resident owner and physical saves.

This is source parity for this admitted ordinary private owner,
not a full-server, official-client or performance result.
