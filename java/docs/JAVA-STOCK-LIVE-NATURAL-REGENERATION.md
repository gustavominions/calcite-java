# Live stock natural regeneration rule

Source: native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`rule_changed`, `regenerates`). The native
rule changes the current world's natural regeneration flag. Each
player's normal peaceful and hunger regeneration consults it at its
own turn; guard behavior is a separate native plugin feature.

The actual Java ticketed player previously retained the rule read
during preparation. Its existing vitals tick now borrows the current
world owner's primitive boolean on each turn, only for the ordinary
vanilla non-recorded factory. Detached/replay callers retain the same
saved fallback. This changes no damage, player-health cap, heal veto,
food calculation, command parser or operator permission; the existing
stock health and hunger owner still applies all normal calculations.

`StockLiveNaturalRegenerationTcpTest`: two distinct actual admitted
synthetic encrypted local peers in a physically saved peaceful
Overworld, pinned bundle and registry. The physical initial rule is
false. A non-operator's identical change is refused by the existing
stock command handler. The ordinary survival player's health12,
food15, saturation0 remain stable for at least 35 owner turns.
The authorized peer executes the existing
`gamerule natural_health_regeneration true`; actual `set_health`
packets and the owned vitals observe health14, food18, saturation2.
The authorized false command then stops regeneration for a further
35 owner turns. The last actual health packet equals the final owner
snapshot and all three cold player NBT values; the rule is false on
cold open, with two healthy drained saves. The original factory fails
`live enabled rule did not regenerate the admitted player` despite
accepting the command.

`OnlineStockNaturalRegenerationGateTest`: current false and true each
override an opposite stale saved value on the actual stock factory;
recorded false/true use their original saved fallback. No new
authority, guard bypass, player/recipient/admission, plugin ABI or
replay behavior, native full-server/TPS or official client claim.
The broader #1689 remains partial.
