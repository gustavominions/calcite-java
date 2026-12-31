# stock saved lectern and catalyst release

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/analog_output.calx:book_pages,analog_output`,
`worldgen/facts.calx:signal_tables`,
`world/sources.calx:source_tick,lectern_below`, and
`world/block_updates.calx` catalyst tick.

The real stock comparator reads the lectern's existing saved Book and
Page. A state without has_book reports zero without a block-entity
read. Written content precedes writable content; even an explicit
malformed or empty component counts as present with zero pages, whereas
a missing writable default explicitly removed does not count. The
progress is clamped and evaluated in native f32 order. A powered
lectern is weak 15 in all directions and strong 15 only upward
(toward its support query); an ordinary due tick clears power with
flags 3 and notifies the blocks around the support below. The existing
stock world has non-experimental redstone ordering, so this does not
add an experimental orientation stream. A due catalyst tick clears
bloom without rewriting its saved cursor list.

`StockLecternCatalystTest` checks 11,110 source-derived page progress
outputs and the no-book guard for every row. Independent binary32
arithmetic over written/writable content, 0–100 pages and page
-2 through pages+2 yielded ASCII numeric rows SHA-256
`7aafdff70ca64847cbf12889d39e533b489edae36ede6bbfaea10f908cb44034`.
It also checks default, negative patch, malformed component precedence,
and non-Int Page cases, plus 192 directional weak/strong values.

The actual held/Anvil fixture runs a comparator from a saved lectern
(4, then 15 after a local owner Page edit); the lectern's saved pulse
release drives the real support-neighbor lamp scheduled shutoff and
the saved catalyst bloom is removed. Four ordered block publications,
exact saved due queues and all three physical block-entity rows survive
reopen, without synthetic sounds/effects or extra random draws. Seven
other focused stock regressions passed. No fresh native server was
built; the comparison is against the source-derived formula and
existing live Java owner. Lectern book placement/menu/page ingress,
native experimental redstone, catalyst cursor ticking and #1753
vibration/mount/cushion behavior remain outside this slice.

## Native ordinary comparator recheck fixture

The later diode survival source requires authenticated `UP / RIGID` support facts before `neighborChanged` can run its ordinary check. The old lectern test used the intentionally incomplete standalone fluid adapter, so its post-page notification correctly returned UNKNOWN support and never queued the comparator. This was a fixture omission, not a production comparator regression. The test now opens the same pinned stock feature facts as the stock owner and proves the physical stone support. It also calls the former UNKNOWN receiver before the actual one and checks that it still refuses to schedule. No production gate or existing assertion is removed.

`java/tools/reference/reproduce_stock_lectern_recheck.py` extracts the actual native `update_output_signal`, positive `NEIGH_DIODE` survival dispatch, diode/comparator check and refresh and front-notification bodies (source SHA-256 `e535098a88eb85dcdcd494f74da885f60066946709e71bc887c51cb142e00311`). The adapter uses actual native Facts, `diode_survives`, `analog_output` and signal functions and fails on loot promotion, removal/drop, custom callback or unrelated mutation. Build the generated `src/stock_lectern_recheck_fixture.calx` with pinned Calx and the local authorized 26.4.1 bundle. Six native rows SHA-256 `ee43d4cc38bdd1e5cdabdca4458a1456eb50981142f378bee1f1c7a182d60b1e` show rigid stone/invalid air, first output 4 with flags 2, two notification attempts retaining a single comparator due at tick 5 with priority 0, refresh to 15 without a redundant powered-state publication, and the collected-batch refusal.

The strengthened physical test keeps all previous checks: source page arithmetic/directional signals, actual UNKNOWN refusal, two ordinary supported notifications deduplicated to one real saved comparator due+2 while the lamp's older due+3 remains, physical Page 4 before comparator output changes, flags 2 for the first power publication, output 4→15 at its due tick, and unchanged catalyst/lectern data and final cold reopen. `StockLecternCatalystTest`, `StockDiodeScheduleTest` and `StockDiodeSupportOwnerTest` pass. This is a stock fixture correction and additional actual native witness, not a change to production permissions, support admission, drops or interaction.
