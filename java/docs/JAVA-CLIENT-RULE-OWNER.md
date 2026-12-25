# live client-facing game rule owner

The pinned upstream `server/network.calx` `rule_changed` applies the client notifications for
`reduced_debug_info` (entity event 22/23, addressed to each player's own entity), `immediate_respawn`
(game event 11, float 1/0), and `limited_crafting` (game event 12, float 1/0) independently of
dimension. The command's success feedback follows the rule change, not its client notification.
Native login obtains the three flags from the current rules.

- The bound multi-dimension owner records each actual change in order, without coalescing toggles.
- The production cohort drains before player-command feedback (even when feedback is disabled) and
  at the normal tick publication point for console/function writes. Only active admitted players
  receive packets. The debug event uses that recipient's entity ID, not the command source's.
- The ticketed login now reads the current immutable rule snapshot, rather than stale open-world
  flags. The existing Java respawn request fallback reads the live immediate-respawn rule too.
  Detached owners without rules retain saved behavior.
- Invalid boolean syntax returns the existing failed command path instead of a Java null
  unboxing exception. Query/unchanged/unauthorized commands do not create notices.

Validation: a real saved multi-realm world exercises seven ordered owner changes, decoding packet
bodies for two different recipient IDs, including both directions and muted feedback. A separate
login test verifies all eight combinations of flags with the other admitted login fields unchanged.
Ten existing tests ran, including the shared/override advance-time owner, game-rule screen bodies,
join/respawn bodies and plugin respawn. The verified registry snapshot was unavailable, so the
prepared-join composition subsection and official-client loopback were not exercised.

This is the rule-change packet/login/previous respawn-owner contract, not a complete game-rule
implementation. Client game-rule screen ingress, newer plugin ABI world/rule event notifications,
weather cancellation, full recipe-book enforcement for limited crafting, and exact official
client respawn behavior are separate work. No change to ABI permissions, registry verification,
or performance claims.
