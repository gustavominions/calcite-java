# Resident blaze hurt-by and alert target

Source: Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/world/mob.calx` (`Blaze.registerGoals`, `blaze_attack_goal`,
`hurt_by_goal`, `target_in`), `src/world/entities.calx`
(`alert_others`, CAL-3171). Upstream #1785.

The ordinary resident blaze now resolves the living resident that hurt
it using the same owner target validity as the prior zombie slice.
Its existing BlazeAttackGoal, hover adjustment, projectile launch and
melee action path read that target's position, bounding box and eye
height. The player target path continues to use the same goal, range,
visibility, arithmetic and projectile random draws. A resident melee
is settled using the existing resident owner and damage event rather
than being published to the player attack queue. A live resident
target is preserved when other blazes alert, as for a live player.

`ResidentBlazeHurtTargetTest` loads actual saved blazes and supported
resident zombies, invokes the actual resident damage settlement,
verifies an alerted ally, a new hurt-by target, preservation of the
other blaze's live target, a real ranged charge and projectile volley,
and a close melee hit attributed to its resident attacker with no
synthetic player attack event. It also exercises the existing player-only
universal-anger restriction. The source-equivalent Java exercise does
not claim an official native server trace duel.

Regressions: resident zombie alert test, 1,152 native player hurt-goal
vectors and eight alert groups, melee reach, fireball trajectory/damage,
projectile owner and 209 physical Anvil blaze-water state rows all pass
with assertions enabled.

Only the existing ordinary blaze/zombie owner and existing resident
types are covered. No new neutral/team/owned target logic, villager or
golem AI, full native goal scheduler, plugin ABI expansion or
performance claim.
