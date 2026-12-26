# Ordinary hostile target's enemy and presence projection (CAL-3171)

Native Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
CAL-3171/#1785:

* `world/mob.calx::follower_at_prey` distinguishes a living
  follower from an enemy (`alive and not body.invulnerable and
  not playing_dead()`). `hurt_by_goal`, `targeting_continues`
  and `valid_target` require the enemy fact; `set_target`
  validates the follower when a nearby mob's hurt-by alert
  assigns it.
* `server/network.calx::players_in_order` includes players of
  the current level that have not been removed, not every
  last-known motion snapshot. `follower_of_with` and
  `valid_target` distinguish living ordinary enemies from
  dead, spectator, creative or invulnerable players.

Previously Java's ordinary zombie/blaze resident target helper
tested only existence, identity and HP, mistaking an invulnerable
living stock resident for an enemy. The stock owner now also
checks its already loaded permanent `Invulnerable` fact.
Temporary damage immunity or cooldown does not set this fact.
An invulnerable attacker can still cause damage and retain its
hurt attribution, and an invulnerable recipient is not prevented
from having its own goals.

For player targets only, the existing hostile roster also
requires the actual level-presence flag and no in-progress
dimension transition, using the same active session observation
as the natural/despawn source witness. A stale loaded and alive
snapshot after removal or realm transition cannot create or
retain a hostile target. Existing creative/spectator/alive
checks remain. Nothing here adds invulnerable-player permissions,
changes damage acceptance, or extends the separate projectile,
peer movement or tempt rosters. Nonstock playing-dead species
and further native player invulnerability/ability data are
not introduced by this patch.

`ResidentEnemyProjectionTest` drives actual held terrain and
physical resident Anvil roots:
- Invulnerable stock resident attackers deal real attributed
  ordinary damage to each of a zombie and a blaze. Hurt-by and
  allied alert do not select the permanent invulnerable
  attacker. Temporary-immunity and ordinary controls are
  selected, including by an invulnerable NoAI alert recipient;
- five physical flush/reopens retain the attacker's saved
  invulnerability and victim's hurt-by UUID and repeat the
  respective target behavior, without removing the attacker;
- 128 existing hostile body turns with a loaded player
  observation: retired presence and crossing realm are refused,
  real current-level survival is acquired, removal clears it,
  creative is refused, survival reentry succeeds, stale
  previous runtime identity does not erase it, death clears it.
  This is the projection of the existing owner observation,
  not an official authenticated client session trace.

Both old independent behavior probes fail (permanent invulnerable
resident taken up, and removed living player taken up). The new
test plus eight existing alert, hostility, despawn, player-turn
and physical search suites pass with assertions enabled.
This is focused ordinary target eligibility, not full native
goal scheduling, custom species, player-ability or combat parity.
