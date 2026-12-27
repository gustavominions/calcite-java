# Native passive score criteria from actual stock player vitals

Sources: `src/server/network.calx::do_tick`, `record_criteria`,
`score_criteria`, `criteria_packets`, `send_all`, `player_name`,
`respawned_player`; `src/world/scoreboard.calx::set_for`,
`for_all`, `score_tag`.

The already admitted live `PreparedWorldPlay` owns a real
`StockPlayVitals` and its actual `PlayerStatus`. A per-body cache now
observes the source-native f32 health + absorption (ceil/saturating
i32 only when scoring), food, air, XP total and XP level. It records
the raw values even if no matching objective exists, and revisits a
new actual status body as native respawn constructs a new Player with
unset recorded fields. An objective added after an unchanged value is
not backfilled. A changed value uses the existing same-world exclusive
stock scoreboard, each criterion in native order and each matching
objective in its actual added order. A fresh score is locked and zero
is omitted in its native row. Only actually changed/fresh tracked score
bodies are produced. An existing static followed-player display is
included when known; unsupported followed presentation is not guessed.

Production binding is one-time to the existing host-owned scoreboard
on the ordinary live stock factory. No new command, guest callback,
permission, entity/UUID lookup, admission or recipient capability.
Plugin, recording, replay or supervised restart paths are unchanged,
and missing factory owners retain the prior behavior. The existing
active-peer broadcast is used only after the scoreboard owner accepts
the entire durable staged cut; denied physical writes restore its
indexes and leave the observation uncommitted. Armor is not projected:
the current owner cannot prove the total native saved attributes. All
other criteria/event/stat gameplay, regional lending and UUID/orphans
remain separate gaps. Java's actual peer turn already emits some XP
packets earlier than native doTick; this is passive value/cache/
score-publication parity, not an assertion of full tick packet order.

Two actual owner witnesses:
- `StockPassiveScoreCriteriaOwnerTest` uses real `StockPlayVitals`
  and exclusive `SavedWorldStart`: initial no-objective observation,
  late-add/no backfill, health source order, raw f32 same-rounded
  changes, followed display-only body, hidden rows, readonly commands,
  denied-write rollback with retry, a real replacement status on
  revive, and cold physical values. Thirteen exact source-transcribed
  SetScore bodies, SHA-256
  `3c2d54f1019062f55d9f55ca1673dc961146b43ac87dd0d53ff4722bda263a20`;
  22 exact physical journal records including the setup commands.
- `StockPassiveScoreCriteriaTcpTest` uses the actual ordinary
  ticketed flat stock world and its existing two local synthetic
  encrypted Play clients (not official clients). Fifteen raw score
  bodies match native-source values and order: the first actor sees
  its five tracked scores, the second sees its five and the first
  admitted peer sees that same second-actor cut. Two exact physical
  scoreboard journal cuts, no duplicate score deltas during idle
  turns, hidden health scores, no armor score and cold reopen.

These are scoped real-owner/native-source witnesses, not a fresh
native executable capture, official client acceptance, complete
scoreboard revision or whole server parity.

The subsequent ordinary armor increment extends the same TCP fixture
to equipped players and six source-ordered criteria: its current
18-body witness is described in
`JAVA-STOCK-PASSIVE-ARMOR-WITNESS.md`. The five-value physical/cache
witness above remains independently unchanged, intentionally providing
no armor projection.
