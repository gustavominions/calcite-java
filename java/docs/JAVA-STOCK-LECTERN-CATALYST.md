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
