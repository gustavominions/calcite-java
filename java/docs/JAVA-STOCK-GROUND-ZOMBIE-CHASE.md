# ordinary stock zombie ground chase

Pinned Calx `0a957126`, #1785, native `world/mob.calx::nearest_goal`,
`melee_goal`, `run_goals`, and `world/navigation.calx`'s
`create_path`, `move_along` and `tick`. The prior stock grounded
zombie used the generic reach-one movement path and approximate retry
counter; the earlier exact airborne `ZombieAttackGoal` was limited to
a navigation refusal.

A known ordinary stock adult zombie constructor can now follow its
actual selected ordinary player through the active ground-melee chase
with native **reach 0**, 35-block follow length, 560 visited-node bound,
no float, and the source health/difficulty fall allowance. The same
target block retains the unfinished path. Its actual retry clock,
same-node retention, next waypoint, look, 20-world-tick canUse gate,
per-turn arm state, and source speed f64(0.23f32) feed the actual
existing neutral movement/collision owner.

Native goal registration order matters: the first full start-pass
attempts the two LOOK registrations *before* melee replaces them.
Their failed draws are consumed here. The first successful one-in-five
nearest-player draw precedes the remaining target goals. Unproved
positive competing LOOK, no initial selection, an exhausted path on
its next full selector pass, unsupported movement, unknown geometric
reads, extra resident/target contexts, weather/light interactions and
a changed holder/body/version all leave this exact candidate. The
turtle-egg search has its own source and is not guessed: this owner
requires mobGriefing=false. This initial source-owner cut withdrew
before close combat; the later [ordinary nonoverlapping strike receipt](JAVA-STOCK-GROUND-ZOMBIE-STRIKE.md)
extends precisely that boundary without changing damage/target/peer
authority. Actual overlap remains outside the isolated movement receipt. Generic pursuit, positive competing idle goals,
general ground navigation and actual strikes aren't claimed here.

The actual tracked mob now projects that source aggression bit in
its transient mob flags. The existing metadata tracker emits dirty
slot 15 with either 4 or zero, including the latter on withdrawal.
No bit is fabricated in persistent NBT or for unknown paths. No new
holder, chunk demand, entity, player, plugin or packet recipient is
admitted.

## source evidence

Native compiler `d41d6e119a66983359184bdde464281da7c4debb`,
release x86-64-v3. Source hashes:

* navigation: 7dc0ecabc381ac0c6cb25e4f4930d71d10e14071c965558d6d35e0fb38c618c0
* mob: 0831628a5cc15f168f4812786a2e44f84d8f9f39002ff863c2828a7a705d9cef
* goals: 76daba77405a97a3520c32d9f6e2b0b72eda4bfc1c0155325d58aa4b2e546440
* path_finder: 576cfd8ee4fc15ee50147c0b57d3a89b4699682e5d0f5df46c51b9f60d988ea7
* living_attr_table: a4f397459cd5cb74ef3bf49279abf05d25c42e7741b9873a8b7025ffda32f37e
* entity_data (AGGRESSIVE_FLAG=4): 583aa486fb7d8cbeb4f562647c46b89898f59a2698cda8397dec0aa3f671bef8

`java/tools/reference/stock_ground_zombie_chase_fixture.calx` calls
real `Mob.loaded` and `Entities.tick_next`: eight 28-turn native
trajectories, both selector ID parities at the same selected seed,
straight pursuit, retained target behind a physically separate static
wall (16 native unseen-positive frames), and two retarget patterns.
All 224 native frames remain active over their observed cut; the
native source returns a second path in 44 of them. Native TSV SHA-256
`b73fd1125e6345f06dcf53652001404f5b4528a3f00626671fe929b52448f512`.

`StockGroundZombieChaseOwnerTest` uses actual FULL physical stone
terrain and Anvil entity roots with both the direct constructor
seed and selected `StockConstructorReservations` owner. **448
physical frames** match raw native body/velocity/rotation, target,
navigator nodes/ID/clock/tolerance/speed, exact retry, unseen, arm and
body RNG registers. The 16 actual step sounds and corresponding
physical STEP receipts match. The actual registry-backed watcher
observes slot-15 transitions. Four real held cobweb edits retire the
active route and lower aggression with slot 15 = 0; restoring the
cell does not recreate a partially unknown path or generate a
duplicate strike. Sixteen physical cold body reopens reset the
transient clocks; ticket demand is unchanged. Native actual strikes
are zero in these chase trajectories; the previously exact dry
airborne melee test still passes all 660 frames and 32 real attacks.
Farm chase (248 frames), cow path lifetime (231 frames), and native
ground-path search regressions remain separate.

To regenerate the source TSV, copy the reference source into the
pinned checkout's `src/test/` with its filename, build the same
release and CPU, then run for modes 0,1,2,3 and entity IDs 1,2 in
that order with arguments `mode id base 28`, where base is 13 for
ID 1 and 14 for ID 2. The physical fixture uses the pinned standard
registry snapshot for the metadata tracker. This is native end-to-end
ordinary body pursuit in its bounded source lane; no broad server or
whole #1785 completion, optimization or authenticated-client proof
is claimed.
