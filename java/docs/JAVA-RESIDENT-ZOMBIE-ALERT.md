# Resident zombie alert target (CAL-3171)

Source: Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/world/entities.calx` (`alert_others`, refreshes both the hurter and
a potential ally's current mob target before alerting), `src/world/mob.calx`
(`hurt_by_goal`, `target_in`, `alerted_to`),
`src/test/cal_3171.calx`. Upstream 3554159633e7c136d7fc6476a1ae01d329a075dd
(#1785).

The ordinary Java zombie owner already remembered the UUID of a living
resident that hurt it (including resident projectile strikes), but
resolved only player targets. A hurt goal can now resolve the actual
loaded living resident, retain it through the existing target visibility,
range and home gates, and pursue it via the existing zombie motion and
melee reach. The universal-anger restriction is only for a player
attacker, as in native `hurt_by_goal`. Allied zombie alerts preserve an
already valid resident target just as they preserve a valid player
target; an ally with no live target can take the alerted one. A dead or
unloaded resident no longer counts as a live target.

Resident melee is settled through the existing owner strike reservation,
armor/effects timing, damage listener and reward/kill-credit path, rather
than publishing an attack to the per-player queue. The actual resident
attacker ID and `minecraft:mob_attack` source are used and no player
credit is invented. A pending strike is consumed at the attacker's turn
action boundary before the alert is returned.

`ResidentMobAlertTargetTest` loads actual saved zombies/blazes in an
entity Anvil store and verifies resident projectile attribution, target
acquisition even with universal anger, an accepted resident melee through
the same owner and callback, a cancelled strike, no player queue leakage,
a live resident target retained when another zombie is hurt, and its
replacement only after that resident dies. This is source-equivalent
behavior for current supported ordinary resident types. Existing
`ResidentRetaliationTest` passes all 1,152 native player hurt-goal turn
vectors and eight alert groups. `ResidentMeleeReachTest`,
`ResidentFireballDamageTest`, `ResidentProjectileOwnerTest`,
`ResidentBlazeWaterTest` (209 physical Anvil rows),
`ResidentSnowballDamageTest`, `ResidentProjectileRayTest` and
`ResidentDamageOverTimeTest` also pass. `ResidentDeathLifecycleTest`
requires the separate verified registry snapshot (unavailable).

This bounded port does not implement new villager/iron-golem AI, neutral
or owned/tame/scoreboard allegiance cases, arbitrary resident species,
blaze resident-target selection, full vanilla hostile goal priorities,
native scheduler trace equivalence, all mob attacks or new ABI events.
The existing player path remains unchanged; no performance claim.
