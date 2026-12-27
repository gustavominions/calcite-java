# Stock scoreboard list feedback

Source: `src/server/network.calx` (`list_objectives`, `list_holders`,
`objective_shown`, `objective_formatted`, `format_list`, `player_holder`),
`src/world/scoreboard.calx` (`all_objectives`, `holders`, `scores_held`),
and `src/chat/component.calx` (`Component.to_nbt`, `Style.write_nbt`,
`HoverEvent.ShowText`). This is a further real stock-owner slice of the
scoreboard work (#1787); it is not a fully ported regional scoreboard.

The existing permission-2..4 commands previously flattened objective and
holder names to unstyled strings. A holder's score listing emitted its
header but never the actual score entries. The actual owner now renders
the objective hash-table iterator order, the holder stream's reversed
hash scan, and each holder's objective rows in the already-owned linked
order. Native brackets and hover preserve the objective's actual title;
the list separator is the gray component, not part of a single literal.
Each score entry shows the actual signed i32, including zero. Existing
admitted online profile names reuse the existing scoreboard name view
with native feedback hover; no additional entity selections or authority
are introduced. Fake and offline names remain literals. All messages are
returned to the existing source only. Quiet/permission gates, mutation
ordering, snapshots, durability and broadcasts are unchanged.

`StockScoreListingOwnerTest` opens real saved scoreboard data through
`SavedWorldStart`, seeded with colliding objective and holder names and
signed values. Its expected protocol bodies are transcribed from the
source component constructors and known native hash slots, not taken
from the candidate's output. It checks exact static title/style/hover
field order and mixed list wrapping, one entry per row, quiet/gate,
existing live name feedback, retained empty holder before reopen, cold
membership/ordering, and zero query-generated physical or broadcast
changes. Two actual mutations retain their exact two rescue records and
cold bytes. Static source-reference feedback SHA-256:
`62608ad691ab979ac1092849517c21e3316c59457f914013a5c3051ac7f5113f`.

Existing holder-order witnesses are adapted to decode the component list
instead of assuming flattened strings; their native order vectors,
packet and physical-digest assertions are retained. This fixture is a
source-derived stock owner witness, not a freshly built native process
comparison. Arbitrary dynamic component resolution, UUID/orphan object
lifetime, per-criteria gameplay and regional loan owners remain outside
this slice.
