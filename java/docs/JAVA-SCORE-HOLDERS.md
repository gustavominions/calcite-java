# stock scoreboard holder order and membership

Scoped source-parity follow-up for original Calcite #1787 at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Original
`world.scoreboard.Scoreboard.holders()` is the forward-table
order of its OpenHashMap(16, .5), not the reverse iterator order
of objective names. Removing an objective removes its scores but
retains even those holders whose score maps are left empty.
Resetting all scores, or resetting one objective when there are
no remaining scores, removes that holder from the live map.
The empty holders have no packed score rows, so loading from disk
does not recreate them.

The original stock Java owner previously derived its holder list
from the remaining flat score rows in insertion order; this lost
empty holders and changed wildcard order. The same native
key-order projection already used by trigger objective suggestions
now tracks holder membership too. The flat score data, envelope,
physical row order and exclusive durable owner are unchanged.
The existing scoreboard player list and wildcard target/source
use forward-table order; empty wildcard reports native
`argument.scoreHolder.empty` instead of an entity error. The
single-holder get/list forms do not select a wildcard. Membership
changes with no physical score change are committed in memory
without unnecessary disk/journal writes. On a refused physical
save both name-order projections roll back, as does the underlying
score state. Failed division/modulo operations discard staged
score changes rather than leaving speculative in-memory changes.

This ports the order/lifecycle slice only. Native packed-map row
order, full formatted list presentation, mutable team commands,
selector tags/scores, missing-source-score creation during
operations, native packet deltas, UUID entity membership and
large-board performance are not claimed. No changes to command
authority, permission levels or saved-world validation/replay.

## verification

`tools/reference/scoreholder_order_fixture.calx` uses original
Scoreboard.create/touch/set_value/remove/reset_one/reset_all/holders,
and reloads the same preserved physical row order. For wildcard
it uses the same holder resolution and order as
`server.network.holders_of` and `operate_scores` (those command
methods are private). Build by copying the fixture to
`src/rig/port_score_holders_witness.calx` in the exact original
checkout, running `calx build --release src/rig/port_score_holders_witness.calx -o holder-witness`
with the pinned compiler, and removing the copied source.

Native TSV SHA-256:
`27e6c243b757b1a4e62cead211ffa8614a760a31e7d70fe8179b960bcb0e31cd`.
Native binary SHA-256:
`31391fa2963a0f16f8e9d20371d45f99d0d3bec7c979cd94a80505335dbb0da7`.

StockScoreboardHoldersOwnerTest runs actual authorized scoreboard
commands through a local exclusive SavedWorldStart, verifies 12
ordered native holder lists: growth 0→64, retention of 56 empty
holders on objective removal, wildcard, growth to 65, shrink to 9,
reset-all, colliding key readd, membership-only reset and cold
reopen. All 64 wildcard-created values are checked. A wildcard
assignment over distinct existing source scores assigns 107 in
the native order. The 202 changed-image rescue batches are
checked against current tick, path and exact on-disk bytes;
a no-byte reset, failed arithmetic and rejected save do not
publish changes, and cold rescue reproduces the final file.
The empty live holder disappears as in native on reload.
StockTriggerCommandTest, StockTriggerSuggestionOrderTest and
StockScoreboardOwnerTest also pass with assertions enabled.
No network, clients, TPS or benchmark claim.
