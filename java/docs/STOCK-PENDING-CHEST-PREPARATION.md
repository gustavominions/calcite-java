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
no observable comparator; the comparator routes below
retain each native intermediate notification. An ordinary held physical entity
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

The existing stock first-open gate initially admitted a canonical comparator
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
authenticated stock opening gates, unique canonical chest, the verified
comparator proof, unmodified verified stock data, and rejects overflow,
luck-dependent, plugin/mod/guest, unknown or other input owners.

This path requires an already owned **unkeyed** ordinary saved world,
named recoverable journal with room, either the existing canonical
physical `data/minecraft/random_sequences.dat` or the exact live initial
absence receipt below, and the current ordinary `StockRandomSequenceSave`
(no pending/owed or conflicting in-flight save). It is not a general
missing-file bootstrap or a generic mixed checkpoint authority. If any of these proofs is absent the source remains pending,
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
level RNG, arbitrary mixed saves, and whole CAL-295 lifecycle parity
remain out of scope. The separate same-MCA cross-column path follows.

## First physical bank of a pristine new world

Native startup makes a dirty `RandomSequences.fresh()` when the
named saved data has no root, then the stock chest's zero seed uses
that actual bank. Do not infer a fresh owner merely because an old
initialized world lacks the file. The paired first-file route is
admitted only by this stock service's own actual initial spawn
operation, before it creates terrain or admits a player. It verifies
the unique exact current, canonical uninitialized first level and
the pristine generator settings-only directory shape (with an optional
empty local plugin-data folder and the existing session lock). No
previous-only/damaged-level, initialized missing name, other saved
state, preexisting terrain/player or selected non-stock source mints
this proof. Unsupported file identity leaves ordinary startup intact.

The new absent source holds the exact physical parent-directory and
generator identities, the exact persisted seed settings and the
witnessed empty RNG target under the same exclusive world lease.
It passes once to the actual startup random-sequence owner, not to an
arbitrary later saver, and rechecks absence and source identity for
each paired attempt. Native-default fresh bank state is created through
the existing live `SavedRandomSequences` loader. Default changes and
earlier real live draws, if present, still belong to that actual bank.

Only when the already admitted zero-seed chest's exact two-record
transaction is ready does the new bank stage create and force a private
file in the existing directory. Its native saved-data envelope, exact
still-absent name, stage and generator identities must be verified
before the same terrain-plus-RNG journal frame is handed off. After the
held terrain descriptor is forced, the exact first RNG image is moved
to its witnessed absent target and the parent directory is forced;
no replacement option or independent retry of a now-visible name. The
actual bank and chest/menu are acknowledged only after both physical
receipts. All previous existing canonical file, ordinary mixed checkpoint,
and scalar retry paths retain their original admission and behavior.
Any uncertain paired write remains fenced for the existing recovery.

The actual first-creation metadata initializer and initial spawn are
exercised before installing the local physical chest fixtures. The
new live bank starts with native salt zero, default inclusion flags,
no sequence rows and no physical file; the test selects the existing
native witness's salt seven through the actual default-setting operation,
without manufacturing any sequence row. The first and second menus
verify 27 native exact slot/item/component placements, four advanced
words, 54 schedule attempts and four accepted receiver ticks. The
first menu is the first named sequence creation and first physical
bank file, in exactly one two-record journal frame; the second uses
the existing named-file owner. Cold reopen preserves both rows.
Two actual process halts at the paired journal and terrain-force cuts,
before the first RNG file exists, prove cold recovery creates the
formerly absent canonical bank along with the exact chest and
receiver queue, using the same existing journal records and recovery
implementation. An initialized historical missing file and a
nonpristine uninitialized world already containing terrain refuse the
same eligible zero-seed chest without changing its bytes, queue, live
bank or missing name. The existing twelve named fills and both
existing-file process-cut tests remain green. The previously generated
pinned native RandomSequences/loot witness is reused; no new native
rebuild or expanded loot/context claim.

## Same MCA, separate held receiver columns

The ordinary source checks above now also admit distinct already held
FULL receiver columns in the chest's **one existing inline MCA file**.
All comparator/read/support/frame checks remain. The observed physical
receivers are retained in the original scan order even if an attempt is
already due, deduplicated or unnecessary. The actual held queue owner
packs each selected column's exact old work and accepted new work at the
same game-time/sub-order cut, in source-first scan order. The typed owner
retains the exact holder roots, optional current named bank preview and
source identity. No receiver-only root may change any non-queue,
non-clock field. A one-block direct or one-stone conducted neighbor can
select at most two other columns. No cross-MCA source, additional region
lease or generic grouped save authority is implied.

Unlike the quiet scalar fixed-seed route, a cross-column source requires
an existing named ordinary journal with its held-region late-force
policy. All selected inline physical before-images, parent/file
identities, replacement capacities, verified stock loaders and current
holders must agree before one native-format journal frame contains
all selected terrain/queue rows. A zero-seed source also contains its
exact canonical saved bank stage as the last row, be it the already
admitted existing or initial physical name. The single open MCA gets
one encoded batch and one force. The optional bank is then physically
published, and all exact receipt bytes verified; only then do the
captured holders/bank acknowledge and the live simulation replay every
schedule attempt before menu exposure. Any uncertainty after the frame
fences the existing recovery owner, never a partial or scalar fallback.
The earlier single-column paths retain their behavior.

The new `stock_cross_pending_chest.calx` witness runs actual pinned
native Level `unpack_loot` and comparator refresh at the shared chunk
corner, for one seeded and one zero-seed named stock stronghold corridor
chest. Direct east and one-stone conducted south use distinct columns;
north/west stay with the source. It records nine placements, twenty
per-slot attempts, six accepted two-tick rows, eight final BE signals,
two exact advanced sequence words and both native cold LevelTicks drain
orders. The two-row TSV SHA-256 is
`ccbbd7846ea216ca493d94734d3eddab435eb5420c58b832fd86d20980a63d24`.
The fixed source's warm accepted E/S/N/W orders are 0/1/4/7, but the
actual cold native queue visits N/W/E/S; the named two-row cold queue
visits S/E. Do not substitute a guessed global warm order after reopen.

`StockCrossPendingChestOwnerTest` follows the real ordinary use packet
and held queue owner for these two menus. It verifies nine physical/private
item placements against the existing exact native-proven roll algorithms,
all native accepted rows and attempts, both final signal sets, exact
named words and per-column saved queue order. Each fill produces one
frame whose three complete terrain images (plus RNG for the named case)
match physical bytes. Two normal cold opens drain all six ticks in the
native cold orders. Two additional actual JVM halts at the durable
fixed-seed frame and after the named three-column MCA force (before the
bank move) cold recover the complete source, queue and optional RNG
state. Cross-MCA boundaries, wrong-facing comparator, absence of the
recoverable owner, and a changed physical receiver before-image refuse
with no partial chest, queue or bank publication/advance. Repeated opens
leave physical bytes and sub-ticks unchanged. The existing fixed ship,
same-column comparator, named stream and pristine first-bank physical
regressions remain green. This is not broader cross-region native save,
other stock context, plugin callback or whole CAL-295 parity.
