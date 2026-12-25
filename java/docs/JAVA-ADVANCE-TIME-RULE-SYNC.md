# Owner synchronization for advance_time

Source: original Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/server/network.calx` (`rule_changed`, `world_state_changed`,
`clocks_in`, `set_plugin_world_time`, `broadcast_sky`).
Relevant upstream #1689 state notifications retain the existing game-rule
and world-clock mutation behavior.

The active stock gamerule command changes the existing world owner's
shared rule. Updating `advance_time` previously affected server clock
advancement and rates calculated on later reads but did not send an
immediate rate update to current clients. The native rule handler sends
the complete effective clock bank, one realm's override where present
and the shared bank otherwise.

A changed advance-time rule now queues the full bank for each open realm
in the same ordered clock-notice channel already used by trusted
per-realm plugin time writes. The earlier pending one-clock update is
sent before the rule's full rate update, so it cannot undo the new
effective rate in the client. The command's existing publication owner
drains these notices before feedback, also with feedback disabled.
Existing paused clocks stay paused; their partial ticks, absolute
values, rates and saved banks are not reset. Query, same-value edit,
other rules and rejected permission levels do not queue a clock notice.
The world factory delegates this rule write to the same actual
MultiDimension owner that runs the clocks.

`LiveAdvanceTimeRuleOwnerTest` opens real saved-world shared and
override dimensions, uses the existing realm time writer, invokes the
actual stock game-rule command against the world owner, verifies prior
notice order and complete decoded clock packets for both dimensions,
pause/resume, no-op, query, permission, disabled feedback and no change
to the game age. Its synthetic registry fixture exercises the regular
packet encoder/decoder path without weakening production registry
digest validation; an operator-supplied verified export can also be
used. Eight focused existing clock, realm save, game-rule packet,
weather sync and plugin tick/clock regression classes pass. The optional
stock realm registry-export packet subsection remains unavailable without
that asset.

No new ABI calls or events are admitted. Native `world_state` and
`world_game_rule` and their notifications are ABI 1.23, outside the
currently admitted Java ABI. The existing trusted world-time capability
and command permission gates are unchanged. This patch does not add
plugin weather mutation/cancellation, client game-rule editing or claim
new ABI event compatibility, official-client acceptance or performance.
