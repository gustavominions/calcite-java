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

This detached comparison opens no menu and does not grant mutation or
access authority. Its original live-sequence refusal remains. The
separate ordinary player-open owner below accepts a narrower live source.
Arbitrary tables, selected packs and command surfaces stay refused.

Native reproduction: build `java/tools/native/stock_pending_chest_fill.calx`
with the pinned Calx source and compiler, using the existing
`stock_loot_empty_level.calx` module, and pass the stock server JAR. The TSV
is consumed by `StockPendingChestFillTest`.

## Ordinary held first open

The already admitted stock use-on-block path now reaches the existing
physical pending chest source, **only** after the ordinary menu checks
for readiness, no open window/cursor/crafting items, current visible
reachable block, border and protected area. The production binding is
the verified nonrecorded stock peer in the declared ordinary stock
realm, with unmodified vanilla data packs and the fixed authenticated
loot and advancement catalogues. The latter checks the complete stock
`player_generates_container_loot` trigger inventory: no supported table
is named, and unknown holder-set forms refuse. In the pinned 26.4.1
bundle these six chest tables have no conditions, quality or bonus
rolls, no entity/origin/level predicate, and only their existing exact
stock item/count/enchant/damage functions. The live compiler checks this
context-free shape, so player luck does not change these particular
outputs. This does not port general GENERATE_LOOT, luck or plugin hooks.

A single ordinary non-waterlogged chest must retain its exact current
physical single-owner pending row and nonzero seed, with no lock, items,
packed/foreign fields or alternate source. The existing normal opening
roof must be present and clear. All relevant stock terrain is known; no
comparator directly adjacent or behind a conductor can observe an
intermediate slot change (the native per-slot comparator owner for an
observed fill remains separate). An ordinary held physical entity
source proves no opaque cat, unknown or nested root affecting the
possible chest obstruction. No entity or chunk is loaded just to
acquire this proof. Spectator, command/direct menu, unsupported contexts,
unknown neighbors, and overflow stay pending.

`StockPendingChestPreparation.prepareLive` shares the exact previously
verified slot algorithm but takes the nonzero physical seed's own legacy
stream, never the stored world sequence supplier. It round-trips and
encodes every generated item through the existing ordinary storage codec
before consuming the pending source. The actual `LivePlayWorld` owner
rechecks the same FULL document, terrain state, unique block entity and
quiet publication cut, then invokes its existing durable column CAS
before exposing the resolved menu. Both pending fields disappear in the
same physical row edit and its private slots are written in ascending
order. The previous chest packet row and ordering are unchanged (private
loot is not client BE update data). No eager worldgen, new storage path,
registry, source, actor or access permission is introduced. The old
`StockStorageMenu` unresolved-keep refusal remains for every other caller.

`StockPendingChestOpenOwnerTest` loads the existing actual End City ship
chest and its seed from physical Anvil with the ordinary exclusive
stock terrain and entity owners. The six prior refusal controls (direct
menu, unknown entity cut, spectator, protection, invisible and unready)
leave exact pending bytes; actual adjacent comparator and opaque cat
controls refuse too. The real use packet opens the ten previously
native-verified slots only after the first physical row save. A genuine
quick-move commits one stack, and repeated close/open plus cold reopen
keep the remaining nine exactly; outgoing private contents match the
physical slot items, the public chest BE packet and unrelated terrain
metadata stay unchanged. The live sequence supplier would throw if
borrowed; the test also compares 24 live sequence-bound seeded plans
across the six tables to the original exact detached algorithm. The
original native differential `StockPendingChestFillTest` remains green
(1,536 rolls, 11,280 placements, 384 extra occupied/overflow cases,
actual native ship seed row); `OpenStorageStillTest` preserves the
ordinary double-chest/player delta path. No new full server parity claim.
