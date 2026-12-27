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
