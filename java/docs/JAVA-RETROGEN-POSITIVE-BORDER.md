# Positive old stock retrogen at the level-34 border

CAL-3243 (#1821), native baseline
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`. The native
`src/server/chunk_jobs.calx:saved_of` and
`src/worldgen/generator.calx:parked_with` paths hold a completed
Decorated body at INITIALIZE_LIGHT. They retain below-zero retrogen
until the target stage and do not repeat the decorated pass on renewal.

The existing actual positive no-placement village-gap owner and the
already-decorated positive old source now feed that same level-34 ticket
path. The production storage owner reads the exact 17x17 physical
sources and binds the proven stock generator, raw center and retained
structure metadata to an opaque receipt. A completed held gap can park
its INITIALIZE_LIGHT body on withdrawal only with its complete
before-image and no pending/existing POI sidecar. A cold decorated
positive source re-holds without running its own feature pass or
rewriting the parked body. Level 33 must recheck the source and whole
physical window before promoting; a stale holder goes through the
existing independently validated resume. No extra chunk ticket,
locate publication, terrain or structure placement, positive mob
admission or custom feature/loader authority is added.

Before this change a directly completed positive gap emitted existing
sections in the generic merge's source-first field iteration order
(`Y` could lead); the same body completed after parking was emitted in
the native chunk-writer section order. Their packet bytes, lengths and
decoded NBT tags were already identical. The direct positive-gap
route now uses the existing stock writer ordering helper, without
changing the generic merge or any palette/field value. The independent
ordinary-terrain control still calculates its own output; its expected
section traversal is projected from the independent raw native witness.

The reproduction script `java/tools/verify_retrogen_section_order.py`
and `java/docs/evidence/native-retrogen-section-order.json` give five
actual native `chunk_nbt` cases (native binary source `6dcf75e8`,
compiler `d41d6e11`) and all their raw byte counts, SHA-256 and
section order. Current `src/storage/chunk.calx` inserts the same
known fields into JavaHashMap; the witness is independent of Java's
candidate code and isolates just section ordering, not whole native
retrogen execution.

`PositiveRetrogenBorderTest` runs both a preterrain and a saved TERRAIN
old village-gap source (old starts from seed 42, current terrain seed 43)
through actual tickets, storage, withdrawal and independent Anvil
close/reopen:

| source | parked NBT | completed NBT | completed packet |
| --- | ---: | ---: | ---: |
| preterrain | 16,990 | 50,090 | 46,256 |
| TERRAIN | 17,735 | 50,796 | 46,773 |

Both complete to the exact raw direct FULL bytes and packet bytes,
preserve all 288 other physical FULL slots, and retain the original
marked structure and retrogen records while parked. There is one
positive feature pass before park and zero on two cold re-holds.
Direct held completion promotes the same buffer; a stale outer window
forces a new resume. Pre-completion withdrawal, stale center and stale
outer-slot controls cannot park. Existing independently reproduced
positive terrain and retained-old-jigsaw gap tests keep the same
decoded content, byte sizes, packets and full raw equality after
applying the observed native section field order to their expected
reference.

## Already-saved positive stage renewals

The same physical owner also accepts already-lit LIGHT/SPAWN and
already-decorated FEATURES/INITIALIZE_LIGHT old positive sources at
level 34. These are distinct receipt types: the existing lit body
needs no generation/decoration cohort, while the decorated body
retains the nine known terrain columns for its pending lighting step.
An already-reached marker-free source is admitted only with the
pinned actual empty original-mob seed proof; marked upgrading bodies
keep the native no-original-mob path. The same full physical window,
current stock settings, exact source bytes and retained start
receipt are required at FULL, without acquiring new tickets. Rehold
and withdrawal never rewrite either kind of already-saved body.
The stale lit receipt may not suppress the existing fresh source
proof. Other border routes and ordinary no-structure fallback
are unchanged.

`PositiveRetrogenStageBorderTest` independently exercises eight
physical source stages with the actual seed-42 village's stock
starts, immutable terrain, 288 present physical neighbor slots and
lighting: LIGHT targeting SPAWN/FULL, SPAWN targeting FULL, reached
LIGHT, FEATURES targeting SPAWN, INITIALIZE_LIGHT targeting FULL,
and reached FEATURES/INITIALIZE_LIGHT. Every valid stage is held at
34 and withdrawn, closed, opened and re-held at 34 before its
level-33 FULL request. All eight results match the same 70,311-byte
physical FULL document and 25,732-byte packet from the actual
independent lit terrain; cold reloads and all neighboring Anvil
slot bytes are identical. No feature/parking run occurs. The four
already-lit routes create zero generation columns, while the four
decorated routes retain nine columns, then use the held promotion
without another cohort. A missing outer slot after each lit or
decorated proof refuses, as do two real reached original-mob-positive
sources. This closes the supported marked and reached positive
saved-stage level-34 lifecycle, not native arbitrary historical
structure placement, positive original mobs, writable partial
neighbors, or the general native scheduler/park-all-neighbor owner.

## Retrogen target before SPAWN but after feature generation

Native `src/server/chunk_jobs.calx` derives `Retro.past_features`
and `Retro.past_spawn` independently (the actual source-extraction
witnesses are described in JAVA-RETROGEN-INITIALIZE-LIGHT.md and
JAVA-RETROGEN-LIT-RESUME.md). The positive no-placement village gap
may use the same below-zero-only feature fence when its target is
FEATURES, INITIALIZE_LIGHT or LIGHT. In each case the original mob
step must be proved empty by the actual current stock generator's
seed. The positive proof, storage admission, final merge and park
all retain this restriction; decorated early targets also require
the canonical old-world range. BIOMES/TERRAIN targets do not use
this path because their unrestricted feature work is a different
ownership problem.

On level-34 withdrawal the actual native `parked_with` rule clears
the marker for FEATURES/INITIALIZE_LIGHT (now reached) and retains
it for LIGHT. The resulting positive decorated physical body
returns through the existing marked or reached holder and performs
only pending light work. No new chunk, structure placement,
neighbor/sidecar write, or positive-mob generation is admitted.

`PositiveEarlyRetrogenBorderTest` checks all six combinations
of the preterrain/parked TERRAIN positive old village source and
the three targets. Each direct completion and the cold/re-held
level-33 completion independently equal the earlier marked FULL
reference, with no difference in raw document or packet bytes.

| target | preterrain park | TERRAIN park |
| --- | ---: | ---: |
| FEATURES | 16,837 | 17,582 |
| INITIALIZE_LIGHT | 16,837 | 17,582 |
| LIGHT | 16,991 | 17,736 |

Each preterrain FULL is 50,090 NBT /46,256 packet bytes; each
TERRAIN FULL is 50,796 /46,773. Old starts remain immutable, the
feature turn runs once and never on rehold, all 288 other physical
FULL inputs remain byte-identical. The seed-14 positive original-mob
draw on the same saved village gap cannot reach the border owner
or be promoted. BIOMES/TERRAIN target shape controls remain outside
the admitted positive gap. The independent positive saved-stage
border fixture also covers the three already-decorated marked
early-target rows, expanding its exact withdrawal/cold/rehold
cases from eight to eleven.
