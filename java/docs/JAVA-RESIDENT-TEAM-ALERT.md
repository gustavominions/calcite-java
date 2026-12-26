# Ordinary resident target/alert allegiance (CAL-3171)

Native pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1785 `3554159633e7c136d7fc6476a1ae01d329a075dd`. In
`src/world/mob.calx::hurt_by_goal`, `nearest_goal`, and
`targeting_continues`, an ordinary stock mob cannot take up an ally
and a target on its own team cannot continue that goal.
`src/world/entities.calx::alert_others` refreshes a resident's old
target and the hurter, excludes allies of the hurter, and calls
`alerted_to` only to replace an absent/invalid target. `set_target` /
`valid_target` refuse a dead hurter. In
`src/world/scoreboard.calx::Allegiance` and `same_team`, the plain
allegiance is the same UUID or the same nonempty team serial.

The existing Java zombie and blaze target/alert lane now reads
the same world's **committed** `SavedWorldStart.StockScoreboardSave`
as its scoreboard command owner. The immutable saved-data identity
caches the team-holder projection; an edit becomes visible at the
next existing goal/alert boundary, including the alert directly
after a damage settlement that committed a team edit. Ordinary
resident holders are canonical UUID strings; a player holder is the
authenticated profile name already held by PreparedWorldPlay. No
new entity/team mutation command, authorization, team packet,
presentation or collision policy is introduced.

Unknown/malformed/duplicate team membership refuses targeting in
this bounded ordinary lane; an observed production player without
its proven holder name does not acquire a guessed team. Standalone
resident fixtures without a world-save owner remain explicitly
teamless. The native class/range and current valid-target retention
semantics remain scoped to Java's existing stock zombies/blazes.
Tame animals, illagers, villagers/golems, other resident owner types,
full goal/scheduler ordering, and world-crossing allegiances are not
activated by this patch.

`ResidentTeamAlertTest` uses real TicketedStockWorld owner binding,
actual FULL saved terrain, physical entity-region and scoreboard
data. The earlier owner fails the first same-team resident hurt-by
condition, whereas the candidate passes:
- own-team attacker is not pursued; distinct team can pursue;
- nearby ally does not take up its own teammate; a differently
  teamed idle ally does, including a team edit committed inside an
  actual melee damage callback immediately before the existing
  alert boundary;
- a real lethal melee leaves the hurter's physical Health=0 row
  without assigning the dead body as another mob's target;
- existing player name target and committed `team leave Alice` /
  `team join red Alice` change the ongoing resident target while a
  UUID-string holder cannot impersonate the player's name;
- malformed duplicate membership refuses acquisition and a cold
  physical reopen restores the committed behavior.

The new suite passed three consecutive bounded runs along with
nine existing target, retaliation, attack-memory, projectile,
selector-count, pause/checkpoint and scoreboard-owner regressions.
This is source-formula / actual Java owner evidence, not a new
compiled full native village duel, official-client or server-wide
CAL-3171 completion claim.
