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
physical single-owner pending row and the appropriate verified seeded
or named zero-seed owner below, with no lock, items, packed/foreign fields
or alternate source. The existing normal opening
roof must be present and clear. All relevant stock terrain is known. The original quiet route requires
no observable comparator; the narrow same-column comparator route below
retains each native intermediate notification. An ordinary held physical entity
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
stable publication cut, then invokes its existing durable column CAS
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
leave exact pending bytes; the incomplete cross-column comparator and
opaque cat controls refuse too. The real use packet opens the ten previously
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

## Ordinary held comparator notifications

The existing stock first-open gate can also admit a canonical comparator
facing the chest directly or through one ordinary stone conductor, in
the same already held FULL column. The existing rigid support, receiver
BE identity and adopted ordinary queue must be proven. The stock
horizontal neighbor, side-signal and diode-front reads must be known;
a conductor's six inputs must be inert stone/air, this exact chest or
its own read-facing receiver. An attached frame is excluded over the
native hanging anchor's full strict 16-block source range using only
already owned physical entity columns. Unknown, opaque, cross-column,
other pending-input, wrong-facing, unproved support and managed
receivers stay refused. No entity or terrain source is acquired to make
the check pass.

Native `unpack_loot` first clears the two pending markers, then builds
successive private Items images in `fill.placed` order. Each slot calls
`update_output_signal` in north/east/south/west order, and ordinary
comparator check only schedules its delayed tick. The scoped plan uses
the existing comparator side math and the same ascending-slot f32
fullness sum for each intermediate image. It retains every schedule
attempt, even when the actual queue deduplicates it, so sub-tick order
advances as native does. It never notifies just once using final Items.

The existing held ordinary queue can stage the exact accepted same-column
image without mutating live queues. The original queue rows and order
must precede the new attempts. One physical column CAS then saves both
the consumed chest and accepted queue rows (including existing block and
fluid work, with the same LastUpdate/delay cut). Only after the receipt
does the real live simulation replay every scheduling attempt, before
exposing the already admitted menu. This avoids losing the comparator
work at a cold cut between chest consumption and the next checkpoint.
No extra notification, storage authority or other menu path is added.

`stock_pending_chest_notices.calx` builds against the pinned native Level
and verified vanilla assets; runs the six real `unpack_loot` calls,
captures native accepted ticks and relative sub-tick count using two
sentinel schedule allocations, then calls native comparator refresh to
capture all final outputs. The 6-row witness (SHA-256
`42bbe669fa152c8540916d436b12b856bbfa5f6cbf399b489117fd991a6a4e70`)
contains 58 placed slots, 118 schedule attempts, 14 accepted priority-0
two-tick rows and 24 final signals. Stronghold corridor accepts east,
south, then north and west on distinct intermediate slots (relative
orders 0, 1, 4, 7; a final-only notification would be wrong).

`StockPendingChestNoticeOwnerTest` opens all six exact seeded chests
through real use-on-block menus from held exclusive physical Anvil,
compares all 58 private slots, the exact native schedule attempts,
relative accepted order and physical per-source queue order before any
checkpoint. Repeated opens consume no new sub-tick orders and leave bytes
unchanged. Unknown frame anchor owner and wrong-facing receiver controls
leave pending bytes and queues untouched. Two cold reopen cuts verify
that all 14 real receiver ticks execute in native accepted order and
all 24 final BE outputs match, with no remaining queue. The previous
ship/cat/incomplete comparator, detached native fill and ordinary storage
regressions remain green. Broader comparator-triggered unpacking,
non-stock/native plugin callbacks, frames, dynamic/conductor reads,
cross-column sources, and the rest of CAL-295 are not claimed by that
comparator experiment.

## Optional physical seed zero: the actual named bank

The same six exact context-free stock tables also name their own
canonical `random_sequence`. Absent or explicit zero LootTableSeed
uses the native RandomSequences loan (not a guessed derived legacy
seed or global level random). Detached reference and nonzero live seed
routes are unchanged. The live scope still requires the exact current
authenticated stock opening gates, unique canonical chest, same-column
comparator proof, unmodified verified stock data, and rejects overflow,
luck-dependent, plugin/mod/guest, unknown or other input owners.

This path requires an already owned **unkeyed** ordinary saved world,
named recoverable journal with room, previously existing canonical
physical `data/minecraft/random_sequences.dat`, and the current ordinary
`StockRandomSequenceSave` (no pending/owed or conflicting in-flight
save). It is not a new file bootstrap or a generic mixed checkpoint
authority. If any of these proofs is absent the source remains pending,
with no alternate RNG or independent write. The full captured bank
includes its actual defaults, all current rows, dirty and acknowledgment
epochs and selected generator identity. Its preview uses a detached
copy of the exact two words, produces the ordered stock fill without
insertion or advance, and rejects every stale bank (including an
unrelated later live draw). The actual source can consume it only
through the typed receipt.

The held stock terrain owner packs the same accepted comparator queue
snapshot from its native per-slot schedule attempts. The dedicated
storage cut verifies the unchanged chest source, every replacement
field, actual physical region identity and exact before-image, then
uses the existing canonical RandomSequences ready stage. It hands the
terrain/queue row followed by that exact forced RNG image in **one**
recoverable native-format two-record frame. No generic ordinary-region,
peer-free mixed autosave or retry gates are relaxed. It forces the held
inline terrain descriptor, publishes and verifies the exact named RNG
file, then replays the native sequence loan to its advanced state and
acknowledges only the captured bank. The existing live holder accepts
the terrain receipt and replays the comparator schedule attempts before
the admissible storage menu opens. If physical acceptance fails after
the frame, the world is fenced for its existing journal recovery;
never a split fallback or independent RNG retry.

The pinned `stock_pending_chest_sequence.calx` witness uses the actual
native RandomSequences lend/give_back, verified stock loot roll and
fill_slots and packs/reloads the real bank between two rounds of six
tables (world seed 42, salt 7, named/world defaults enabled). The
detached native world context rejects all unrelated reads. It records
ordered slot/item/component SHA-256 bytes and the two advanced words
for each source (12 rows, SHA-256
`ce6eec7f2308fd8c264fe0d5d1e1e6e79de555f6faf43349ffb0d9d8a8a31fe5`).
The previous fixed-seed native Level witness separately proves the
real comparator per-slot notification order; this reference isolates
the zero-seed named stream and bank codec, rather than claiming a new
native Level/TCP run.

`StockPendingChestSequenceOwnerTest` commits 12 actual ordinary chest
menus from exclusive physical Anvil, with 81 exact ordered placements,
24 advanced sequence words, 162 comparator scheduling attempts and
24 accepted same-column receiver ticks, through two cold level owners.
Each fill has exactly one two-record native-format journal frame whose
complete terrain and RNG payloads equal both physical files. Refusals
and repeated opens leave exact bytes, sub-ticks and current bank
unchanged; an unrelated unhanded draw invalidates an old preview, remains
dirty on refusal, then survives and is acknowledged in the selected
physical bank. Two real child JVM halts after the durable frame and
after the terrain force (both before the RNG move) cold recover the
paired complete chest, queue and bank through the current saved-world
recovery owner. The fixed-seed ship, detached 1,536+384 native roll,
same-column comparator and ordinary storage regressions remain intact.
Other stock loot tables, unverified or keyed world sequences, global
level RNG, cross-column notifications, arbitrary mixed saves, and
whole CAL-295 lifecycle parity remain out of scope.
