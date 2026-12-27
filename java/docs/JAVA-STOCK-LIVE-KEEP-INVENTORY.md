# Ordinary scalar stock keep-inventory death and respawn

Native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`rule_changed`, `player_death`,
`drop_all`, `world_respawn`, `respawned_player`, `can_drop`).
The current world keep_inventory rule is consulted at death for
items and XP, and independently at respawn for the new player copy.
If it changes true→false while they're dead, the respawn only
copies old stacks that could not be dropped. For ordinary stock
scalar stacks, `fits_stack_save` in `src/registry/components.calx`
accepts the no-custom-components case. Their score and selected slot
are kept only on a keeping respawn, and their XP seed is retained.

The actual Java ticketed owner now uses the current live stock rule
for a **new** proved scalar death, not its frozen prepared rule.
The death plan, item/XP owner, health gates, checkpoints,
combat, statistics, and death event paths otherwise remain intact.
The ordinary scalar proof excludes open menus, cursor/grid stock,
nested/custom/unsupported component patches, and unknown encodings
(the narrow damage-only scalar patch is also allowed). Unsupported
state and already-dead/recorded/detached admission retain earlier
behavior. No claim of a generic can_drop port.

The current rule is re-read at respawn with the same live proof.
A proved non-keeping respawn consumes the retained old scalar
inventory/equipment in place, with selection zero, without another
death, drop or statistic. The distinct current-rule callback runs
only after the existing dead session has committed its replacement
motion and saved-realm carry, before its respawn packet group is
emitted. It cannot discard stock at a refused respawn preflight.
The legacy fallback packet/mutation route remains unchanged.
If the scalar proof disappears, the earlier death's keep choice
is retained, preserving unsupported stock rather than guessing.
For the new proved route, the native score/XP seed retention is
applied at respawn. Java deliberately retains its existing
anti-duplication rule: an already-dropped XP total is zeroed at
death, so false→true cannot re-credit it from the old body.
The native copy reads the old XP fields when keeps=true; this
specific edge is not claimed as exact native XP duplication.

`StockLiveKeepInventoryTcpTest`: four physical stock worlds, two
distinct actually admitted synthetic encrypted peers per world,
initial saved rule opposite to the death rule. Real existing
saved burning-state damage kills an ordinary survival player
only after the authorized current command enables fire damage.
Non-operator keep rule writes are refused. The existing authorized
gamerule command sets keep_inventory at death, and again where
it changes before the actual client respawn request.

- KEEP→KEEP: no item/XP entities; retained stone2, iron boots,
  selected2, XP level3/total27/progress.25, score7 and XP seed77.
- KEEP→LOSE: no item/XP entities at either cut; old scalar stock
  and XP/score discarded by respawn, selection0 and seed77 retained.
- DROP→KEEP: exactly one stone stack, one boots stack and XP21
  emitted at death; no second drop and no re-credit of already
  dropped XP, selection2/score7 and seed77 retained.
- DROP→LOSE: the same death drops and XP21 only once, empty
  respawn stock/XP, selection0/score0 and seed77 retained.

Actual respawn, position and health/XP/content packets verified,
eight healthy drained saves, exact cold inventory/equipment/XP/
score/selection and physical item/XP sidecars, one death statistic
per run. The unmodified production baseline in KEEP→KEEP
accepts the live true command yet spawns two items at death
instead of zero. The final candidate includes the admitted-only
respawn callback and reruns all four physical cases.

`StockScalarKeepInventoryTest` verifies nested/transient rejected
states remain unchanged, accepted scalar inventory/equipment
clears, native score and XP seed behavior, no re-credit, and
an unowned respawn cannot run its discard callback.
`OnlineStockKeepInventoryGateTest` verifies live current true/
false and recorded prepared fallback. No new combat, damage,
admission, authority, recipient, plugin ABI, replay, or generic
non-droppable handling. #1689 remains partial.
