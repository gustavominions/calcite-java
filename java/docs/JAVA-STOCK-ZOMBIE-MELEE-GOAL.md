# Stock airborne ZombieAttackGoal (#1785)

Native Calx `0a957126`, `world/mob.calx melee_goal` and
`goals_step` distinguish target selection from the attack goal. The
ordinary zombie's native ground navigation cannot create a path while
unsupported in dry air. The melee goal may still start when its existing
living target's hitbox is within reach. CanUse is a full selector-pass
operation, checks at most once per 20 ticks of **game time**, and updates
last_check even when that check finds no reachable target. A start
resets its attack and retry counts; a reduced pass ticks an active goal,
and the next full pass stops it because its navigation is done. An attack
requires both actual reach and sight. On each start the native attack
cooldown begins at zero, then rises to 20 only for an accepted goal
strike. Retry base count, target displacement threshold, random draw
bound, distance penalties and the failed-path penalty follow the source;
the target's eye look uses the source's 30 degree yaw/pitch cap. Zombie
arm and aggressive counters are explicit.

The previous Java owner checked reach and sight every turn, attacking
even at game time 1 and ignoring the earlier failed goal check. This
port uses the existing ordinary stock resident's active attack dispatch
and previously selected player or resident identity. Only the dry
stationary unmounted adult zombie with NoGravity, no equipment,
no effects/complex attributes, no pending physical movement, and a
complete held nonoverlapping body enters the native path-refusal owner.
The existing real collision collector proves zero movement, no support,
and no unproved shell cells: held air may use the row fast path; a
nearby neutral full stone wall can occlude sight without contacting the
body. No path is fabricated and no new holder is admitted. If the
physical witness is lost, the exact transient goal is retired, and its
remaining strike cooldown fences the existing fallback against an
immediate duplicate. A partially unknown goal clock cannot restart
until cold re-admission.

The source witness `java/tools/reference/stock_zombie_melee_goal_fixture.calx`
uses actual `Mob.loaded`, existing native target receipt and
`Entities.tick_next` with a living player Follower and actual
`GoalSelector.debug_entries`. Its 660 rows cover ten trajectories:
both entity-ID selector parities, new world time and resumed world time,
a player entering/leaving native reach, a neutral held sight wall,
the failed attempt's 20-tick gate, and two cold constructor reentries.
There are 32 actual native attack receipts. The Java test obtains the
target from the existing resident selection owner, checks the real
held sight ray, compares all 660 native attack counts, running state,
lastCheck, cooldown, arm and aggression flags, position and delta IEEE
bits, actual attack source/target/damage and the persisted MCA body on
every turn. Ten cold final bodies and two cold mid-session bodies keep
goal state transient. Five physical unsupported (gravity, motion,
attribute, opaque sidecar and overlapping player) inputs remain out of
the new lane. A sixth withdrawal changes a held cell to an unsupported
shape after a real first strike, preserving subsequent real cooldown
and refusing to restart on restored geometry. The previous Java source
fails at mode0/id1/turn1: one attack versus native zero.

The retry counter uses the native state transition but the broader idle
and target acquisition random stream is not yet native; individual
retry random outcomes are deliberately not claimed identical. The test
checks their native bounds and exact unaffected attack cadence. The
airborne refusal makes any retry unable to create a movement path.
General grounded navigation, path reuse/stuck lifecycle, acquisition RNG,
idle look/turn presentations, full combat/loot/effects and other species
are unchanged; native attack timing here does not assert their parity.
Thirteen previous resident reach/attribute/selection/alert/look suites
passed. No new species, plugin, guest, target or attack authority.
