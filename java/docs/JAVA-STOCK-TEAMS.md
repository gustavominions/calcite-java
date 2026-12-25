# bounded stock team owner and first Play scoreboard state

Source-parity slice of original Calcite #1787 at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. It covers the
previously absent live team membership and visual-color owner, not
the original large-scoreboard performance optimization.

The existing exclusive StockScoreboardCommands owner now admits
`team list`, `team list <name>`, `team add <name>`,
`team remove <name>`, `team empty <name>`, `team join <name> [holder]`,
`team leave <holder>` and `team modify <name> color <color|reset>`
at the existing stock operator permission 2–4 only. The follow-up
below also covers bounded static display name/prefix/suffix.
The advertised operator tree still has no gameplay-policy branches. Existing live player target selection and
tracked-holder wildcard order are reused; resident entity/UUID
targets, quoted holder forms and unavailable selectors are refused.
Named admitted player holders use the existing display context.
No new command authority or changes to the player directory.

Team order follows the original OpenHashMap(16, .75) reverse scan
for wire/list, forward scan for packed teams; plain members follow
native JavaHashSet bucket order. Moving a member, even to the same
team, emits the original per-member RemovePlayers then AddPlayers.
Native Add and subsequent Update, Remove, Empty, color changes,
unchanged/error behavior, team/member order and exact packet bodies
are preserved in the supported scope. The existing locator RGB
and live chat-data projections reflect the committed team state.
Edits stage a copy, build packet bodies, then pass through the
same scoreboard save/journal owner before publishing any packet.
Refused/no-op writes preserve the existing file and no uncertain
save is bypassed. Recognized plain/default Team rows canonicalize
to native default omission when a team edit is committed. Other
raw rows are preserved, and malformed/duplicate membership cannot
be edited through the team owner. Non-default policy rows and
component rows outside the supported static visual codec are read-only, and are not
advertised in team join packets. A team mutation cannot move a
member out of or into an unsupported policy.

The former bootstrap-time scoreboard capture was not delivered by
the normal acknowledged Play path. The stock cohort now binds a
narrow current scoreboard join supplier on its existing owner.
The active Session takes that current committed snapshot on its
first owner turn, before input/chunks and subsequent deltas, with
team Add packets ordered before tracked objective/display/score
packets. The ordinary score mutation snapshot is separate: it
never re-adds teams. The session validates only the existing typed
team Add / scoreboard Add/display/score packets, known references,
unique names/slots/rows and existing egress budget. It rejects
duplicates, wrong-phase methods or unrelated packets, publishes
the snapshot once, and leaves the normal eligibility and auth
paths untouched. The existing plugin callback wrappers delegate
the same supplier; private replay uses the same first-owner state
callback for new recordings. Legacy recordings/registry resume,
deltas to players outside the current active recipient cut
(including during pending realm acknowledgement), full native
formatted command feedback, waypoint packet timing, gameplay
team restrictions (PvP/friendly fire, collision, death message,
visibility), dynamic component resolution, nonplayer targets,
and complete #1787 are not claimed. No new ABI or optimization.

## verification

`tools/reference/stock_team_fixture.calx` uses the original
Scoreboard team mutation/pack/load APIs and original
ClientboundSetPlayerTeam writer; the private network.team_command
per-method packet sequence is driven against those APIs. Build
by copying the fixture to
`src/rig/port_stock_team_witness.calx` in the exact original
checkout, running `calx build --release src/rig/port_stock_team_witness.calx -o team-witness`
with the pinned compiler, and removing the copied source.

Native TSV SHA-256:
`57bd9ac5f9ddffcda6fa536f38652590919d386704efd6147b105e453c6d2e2f`.
Native binary SHA-256:
`32519f9f6a5ac6c379eeafefaa0749d201b35f07927e1195bec52e1b18239b36`.

StockTeamOwnerTest executes 78 native-reference command outcomes
through the real exclusive local scoreboard owner, checks
translation keys, ordered full team NBT after every command and
154 exact original protocol packet bodies including join snapshots,
all five methods, repeated membership, collision-key ordering,
table growth to 31 teams and shrink, remove, empty, color and
reopen. It checks actual list name order and locator colors, 70
byte-equal rescue batches plus a separately loaded canonical
default row, no speculative packet publication on refused writes,
exact cold recovery, unchanged ordinary score mutation packets,
policy refusal and serialized tree/permission checks for levels
0–4. Unsupported loaded policy data remains unchanged.

StockScoreboardJoinStateTest drives the existing first-owner
BoundedPlayTranscript path with a transport-free local fixture:
a stale bootstrap view is superseded by the current committed
board, exact initial bodies appear once in order before the first
input call, and later color mutation sends Update only. Duplicate,
wrong-phase and wrong-order packets are refused locally. The
existing StockScoreboardOwnerTest, StockTriggerSuggestionOrderTest,
StockScoreboardHoldersOwnerTest, PlayTeamPacketsTest,
PlayScoreboardPacketsTest, StockChatNamesContextTest,
StockParticleCommandTest, TicketedStockWithdrawalTest and
StockSelectorOrderOwnerTest also pass with assertions enabled.
No native/full server session, external network or official client
is claimed; there is no speedup or TPS measurement.


## follow-up: static visual display name, prefix and suffix

Original team add with a custom static display name first sends Add
with the default name, then Update with the supplied display.
Display-name changes report the original unchanged error;
prefix/suffix always send Update, even where the canonical NBT is
equal (no unnecessary physical save). Empty prefix/suffix values
are omitted from saved rows and remain empty strings in the packet.
The existing stock chat/team-message presentation uses the same
committed canonical metadata.

The supported component subset is literal text, named/hex color,
the five ordinary style flags, nested static extras and list
shorthand. It uses the existing command component parser and
BlockSavedText canonical codec behind a recursive allowlist.
No selector, score, NBT, translation, click/hover action, font
or other dynamic/unsupported component is admitted. Native
Component.to_nbt inserts contents, extras then style into its
default JavaHashMap; the visual codec restores that exact small
field collision order before packet encoding instead of inheriting
an intermediate map's order. Recognized static styled saved team
records can now be loaded and edited under the same default-only
gameplay-policy restriction. Unsupported records stay raw/read-only.

The same op 2–4 tree exposes only the added static component
branches (add displayName, modify displayName/prefix/suffix);
unavailable component resolution and unsupported gameplay rules
are refused. Native friendly-fire is a player-cause rule, not
only melee/sweep: player-owned/unattributed projectile sources
in the existing Java damage paths are not yet equivalent, so no
friendly-fire option or global enforcement claim is added.

`tools/reference/stock_team_visual_fixture.calx` uses native
Component.from_nbt/to_nbt, Scoreboard and TeamBody packet writer.
Build in the exact original checkout as
`src/rig/port_stock_team_visual_witness.calx` and remove the
temporary source afterward.
Native TSV SHA-256:
`fa6fa3584ae5df41eefb5bf3b87aa4bdcfe74fe2e6d49c31cb60f56a97ee49af`.
Native binary SHA-256:
`1213349f306b917e19e8c5da50af5be8d9d009ccb9a61969e3148f57ed0ef20e`.

StockTeamVisualOwnerTest verifies all 14 command outcomes and
complete logical team NBT after each, 21 original packet bodies
byte-for-byte (including first Add/default then Update, supplementary
Unicode, hex color normalization, mixed static extras and list
shorthand), and 11 verified rescue batches. Live chat player
prefix/suffix and team message display match the committed NBT;
unchanged Updates, readonly refusal, dynamic metadata and
permission refusal do not write data, replay restores exact bytes,
and reopened static styled records remain editable. Nine prior
team/first-Play, owner, selector-tree/trigger, packet and chat
regression suites passed with Java assertions enabled. No official
client or further gameplay/policy/performance claim.
