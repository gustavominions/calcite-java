# Current stock environmental damage rules

Native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`rule_changed`, `player_hurt`) and
`src/world/damage.calx` (`DamageRules.spare`): the current world's
drowning, fall and fire rules are independently consulted when a
player's existing damage type is checked. Freezing, arbitrary
plugin damage/guards, broader entities and new damage types are
separate.

Java's actual ticketed player previously captured these three values
when preparing its player file. The world owner now offers a
read-only primitive 3-bit current stock mask, sampled in both the
existing environmental tick and accepted-movement routes. The
eight immutable decoded rule records are shared, with the old
prepared record used when its values still match. No per-turn
rule-record allocation, new damage category, altered damage amount,
hurt/armor policy, movement path, command/permission, recipient,
admission, replay or plugin ABI change is introduced. Detached and
recorded owners retain their existing prepared mask.

`StockLiveEnvironmentalRulesTcpTest` opens the actual production
factory with pinned stock registry/bundle and a physical Anvil
floor, source water pool and ordinary saved player vitals. Four
independent worlds with two distinct synthetic encrypted peers
each. The initial physical drowning/fire/fall rules are all false.
Identical non-operator commands are refused; the authorized peer
uses the existing stock GameRule command and only its selected
current rule changes.

- Drowning: the actual underwater eye/air cycle advances with
  health20 while disabled, then the first existing drowning hit
  after enable gives health18. Disabling again leaves 35+ owner
  turns stable, air still advances.
- Fire: the actual saved burning timer advances with health20
  while disabled, then the first existing on-fire hit after enable
  gives health19. Disabling again leaves 35+ turns stable while
  the burning timer continues.
- Disabled fall: real accepted movement packets land from y71
  through y67.5 onto the physical stone at y64, with health20
  and cleared fall distance.
- Enabled fall: same actual route after the existing authorized
  rule change yields health16; disabling again retains that value.

The actual last health packet equals the cold player NBT and all
three cold game rules are false. Eight healthy drained saves and
both physical landing positions/fall-distance resets verified.
Each enabled case fails on the unmodified factory after accepting
the rule command: drowning and fire have no first hit, and enabled
fall remains health20 instead of16.

`OnlineStockEnvironmentalRulesGateTest` verifies all 64 combinations
of current and saved three-rule masks through the actual factory,
plus 16 recording fallback comparisons. This is the existing stock
damage owner's current-rule semantics, not a fresh native full-server
packet replay or an assertion of every native tagged damage source.
Broader #1689 remains partial.
