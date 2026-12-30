# stock pending chest preparation

Native `world.container_loot.fill_slots` shuffles the available slots,
keeps multi-count stacks in split order, skips draws for singleton ranges,
splits while more slots remain, flips a coin only for parts larger than one,
shuffles the final stacks, and pops available slots. The exact order and
overflow state are retained.

Detached preparation accepts a held stock FULL column with a canonical
single, non-waterlogged chest at its saved coordinate. The saved section
and held block must agree; the pending block entity must be unique,
unlocked, without unrelated fields or existing items, and carry a nonzero
seed for one of the six previously verified stock chest documents. Only
that seed and the verified stock registry are used. The original document
is untouched; the prepared document clears the two pending fields and
saves the resolved Items in ascending slot order.

The native witness compares 1,536 full rolls, 11,280 ordered placements,
384 occupied/overflow tests and every next RNG word. For an existing
physical owner, the actual End City ship placement produces a pending
chest at (15,64,15), seed -6569219932963525932. Its ten resolved slots
match the native witness. The test exclusively holds the fixture Anvil
file, checks the exact original bytes, saves/forces the prepared result
and reopens the FULL column cold. All ten stacks decode; unrelated chest
fields are unchanged; repeat preparation refuses after the pending fields
are removed. Wrong source block, unrelated field, zero seed, packed marker,
unsupported table, and a live sequence owner all refuse.

No live menu is opened or changed. The live owner's existing pending loot
refusal remains; live player luck, comparator side-effects in exact
order, the GENERATE_LOOT event, and the production held-region transaction
remain separate. Arbitrary table names, selected packs and command
surfaces receive no new admission. A detached plan is not a public
mutation capability or a substitute for an exclusive durable storage owner.

Native reproduction: build `java/tools/native/stock_pending_chest_fill.calx`
with the pinned Calx source and compiler, using the existing
`stock_loot_empty_level.calx` module, and pass the stock server JAR. The TSV
is consumed by `StockPendingChestFillTest`.
