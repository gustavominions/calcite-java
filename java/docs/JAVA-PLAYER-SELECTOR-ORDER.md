# stock player selector join and entry ordering

Scoped source parity for Calcite #1789 at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. The original
`network.players_found` begins a player-only selector in global
join order (`by_joining`) or dimension entry order (`level_order`).
Its nearest/furthest distance sort preserves the incoming order
on ties; arbitrary limits take the first matches of that order.

The Java stock selectors previously inherited their cohort list
from socket acceptance order. Configuration completion can be
reordered; dimension transfer or respawn can also re-enter a
player later without changing their global join. The existing
ConfigSpawnBridge commits a monotonic entity ID from StockEntityIds
on the tick owner, after late acknowledgement. This provides the
relative join order for the current stock cohort. A separately
bound cohort-local entry counter stamps successful current
Session.withTicketedPlayer and Session.arriveTicketed owner
operations (the latter includes dimension transfer and same-level
respawn after retirement). Normal movement, acknowledgement, failed
arrival and death retirement do not allocate a new entry ordinal.
The non-ticketed current cohort session stamps its initial open.

PreparedCohortService projects these order values only into its
already eligible command/signed-chat player snapshots. The stock
player-selector evaluator uses the join ordinal globally and the
entry ordinal for existing level-limited selectors when every
candidate has an owner ordinal, then uses the existing stable
distance sort, limit and filters. Detached callers without this
metadata retain their supplied order. No changes to active-player
eligibility, authority, permission checks, transfer authorization,
entity identity, view/ticket ownership or new selector options.

The native full entity arrival/section scan, nonplayer entities,
different world entity orders, player type/tag or scoreboard
predicates, alive-filter changes, native RNG shuffle parity,
hot restart and non-cohort replay/legacy world-transfer ordinals
are outside this slice. There is no optimizer or TPS claim.

## verification

`tools/reference/player_selector_order_fixture.calx` uses the
original public command.selector parser, area, distance and
limit values, and the small player-only order/limit traversal
from the private network.players_found, level_order, by_joining
and by_distance functions. It explicitly supplies a six-player
synthetic directory in a different socket, join and level-entry
order; no native network session or actual full entity owner is
claimed. Build by copying to
`src/rig/port_player_selector_order_witness.calx` in the exact
checkout, running `calx build --release src/rig/port_player_selector_order_witness.calx -o selector-witness`
with the pinned compiler, and removing the copied source.
Native TSV SHA-256:
`16667397baf70f3816f27655b2d61cbeffd2c414589b9835e3ea90763755c174`.
Native binary SHA-256:
`98124edfba42e66d6f8a68ce5b3d2e1426077acad0c79354b382ac118bd7b979`.

StockSelectorOrderOwnerTest matches all 29 native lists spanning
arbitrary, nearest/furthest ties and limits, bounded/open distance,
box, empty selection, transfer away/back and same-dimension
respawn. It also executes the same selections through existing
scoreboard player set commands on the actual exclusive local
saved-data owner and verifies exact ordered physical score rows
and 57 corresponding byte-equal rescue journal batches. No
writes for the empty target and no new authority or unsupported
team predicate. The old no-metadata supplied-order path remains.

ConfigSpawnBridgeTest proves committed join ID ordering with two
prepared owners sharing the actual monotonic StockEntityIds,
first prepared A but B acknowledging/committing first: B=1, A=2.
TicketedStockWithdrawalTest uses actual ticketed level entry,
death retirement, another level owner entry on the same clock,
failed dead arrival refusal, then same-world respawn (ordinals
1,2,3), and actual carryTicketedView destination-and-back arrivals
(1,2,3) with no additional acknowledgement stamps. Existing
movement/ticket/removal/realm batch flow assertions all pass.
SignedMessageSelectorsTest, CommandSelectorsTest, and existing
trigger/holder ordering tests also pass with assertions enabled.
These are local deterministic source/owner fixtures, not a
native server or official-client cross-world test.
