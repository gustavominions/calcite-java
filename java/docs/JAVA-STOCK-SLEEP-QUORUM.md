# Live stock sleep quorum

Source: native Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`src/server/network.calx` (`rule_changed`, `sleep_through_night`),
`src/server/play.calx` (`sleepers_needed`). Native game-rule updates
immediately replace the rule consumed by the sleeping cohort. The
required number is the wrapping i32 product of active players and the
current percentage, converted to f32 and divided by 100f32, ceiling,
then saturating conversion to i32 and a lower bound of one.

Java's existing cohort previously read `SavedWorldStart.sleepingPercentage`,
a frozen startup rule, even after an admitted operator changed the live
rule. The actual OnlineWorldFactory now provides a read-only current
rule for the existing ordinary vanilla non-recorded Overworld wake
owner with verified default global clock. The existing sleeper roster,
quorum/100-deep-turn gate, command parser/permissions and wake operation
are unchanged. Detached, recorded, other realm and local clock
override owners retain their earlier fallback. Native sleeping-status
announcements and other bed/gameplay semantics are separate.

`StockSleepQuorumTest`: 400 native cases, including 0/100+ percentages,
f32 boundaries and wrapping i32 products. Native source blob
`b96ee7863db75beb9733f1ac59415a30ba4bd5ee`, verified at the pinned
GitHub revision; `tools/reference/reproduce-stock-sleep-quorum.sh`
extracts the original method unchanged for execution with Calx. Exact
fixture SHA-256 `de098756c68ce1809cb0d6d1b83ab9e64ffd507e3f5afcaccc571f5f5da1563f`.

`StockSleepQuorumTcpTest` uses two distinct actually admitted synthetic
encrypted peers, a real physical stock bed, and the production world
factory with pinned stock assets. The existing command ingress invokes
`StockGameRuleCommands.execute` using the peer's verified operator level
and returns its native translation response. A non-operator's identical
change is refused and cannot change the rule. The original 100% rule
requires both active peers: one remains sleeping for at least 110 turns
without waking. The other authorized operator changes the rule to
50%; the sleeper wakes on the same owner barrier, with the actual
paused clock at 24000. Two healthy saves, cold rule 50, and the cold
Anvil bed's unoccupied halves are verified. The unmodified owner fails
`live authorized rule did not release the deep sleeper`, despite the
accepted live rule change.

`OnlineStockSleepQuorumGateTest` additionally verifies the actual
factory's current 100→50 read, unchanged startup 100 snapshot, and the
other realm, local override and recording controls. No new command,
permission, admission/recipient, ABI, replay capability, or full native
#1689 plugin events are claimed.
