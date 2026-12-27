# Native static followed-score display

Sources: `src/server/network.calx::change_scores`, `operate_scores`,
`holders_of`, `player_holder`, `named_holder`, `shown_of`,
`player_name`; `src/world/scoreboard.calx::set_value`, `score_tag`;
`src/server/play.calx::team_display_name`, `decorated`; and
`src/chat/component.calx::Component.to_nbt`, `Style.write_nbt`,
`ClickEvent.to_nbt`, `HoverEvent.to_nbt`.

A followed (`display_auto_update`) score now sets the native name
component when its already-admitted ordinary player holder supplies
one. Same value + changed display is a changed score; same value +
same display is silent. Named fake/offline and wildcard holders have
no display supplied, retaining explicit/current display. Merely reading
a source (even an auto-update source) never updates its display. Swap
sets both displays in native target/source access order, including the
same-key alias, and sends only changed tracked rows.

The existing scoreboard's static reverse membership owner supplies the
prefix/suffix/color. The exact saved/display NBT uses source
`JavaHashMap` ordering, native all-string or mixed list shapes, and the
already-admitted player's native decorated name. No new name resolution,
rank data, recipient, privilege, chat path or game-world ownership is
introduced. Literal ordinary names, wildcard, and already supported
bare @a/@s are covered; nonstatic team rows, qualified/dynamic
selectors, UUID lookups and missing read-only source admission retain
their prior path. The stronger Java physical/journal rollback remains
unchanged.

`StockScoreAutoDisplayOwnerTest` exercises the actual exclusive
`SavedWorldStart` owner, same-value changes and no-ops, fake/offline
retention, wildcard preservation of explicit live display, ordinary
player selection, both plain and styled/mixed teams, actual team edit
to all-string shape, fresh decorated zero, hidden durable rows,
source-only zero touch, both modified swap entries, alias, native-style
raw packet/saved component ordering, failed division and denied-write
rollback, no new dynamic qualified-selector behavior, and cold reopen.
Eleven source-transcribed score bodies are byte identical (SHA-256
`d0eb8b1b09dadefc59ddfe449bef7186ed974d5c45b02d0911710a0b50595f2d`);
12 exact corresponding physical journal records, including the real
team suffix edit. On reopen the unchanged followed score emits nothing
and keeps exact saved bytes. The older 3,072-row operation witness
still retains its existing exact seeded packet/physical results.

This is a scoped static stock scoreboard owner increment for #1787,
not complete regional loan/UUID/orphan/gameplay parity or a fresh native
process run. Other existing command feedback/admission limitations
are not claimed closed.
