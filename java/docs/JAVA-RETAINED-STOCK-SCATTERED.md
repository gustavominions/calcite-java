# retained native stock scattered single-piece starts

Native `load_start` preserves the old settled piece geometry
and its original placement flags. Desert pyramids, jungle
temples, swamp huts and buried treasure mutate their saved
start during post-processing. Ocean monuments reconstruct
their one large building on load via `monument_again`.
None of these five stock definitions has a terrain beardifier,
but their positive start/reference maps are retained.

The terminal saved stock receipt now recognizes all five
ordinary Overworld single-piece families. It checks the
authenticated unoverridden definition, exact corresponding piece
class, single native piece, required orientation and bounded
stock geometry/anchor. The canonical complete saved start must
round-trip without change. Desert pyramid height retains the
native 0–2-block sink; jungle/hut average height matches the
saved base; unplaced scattered pieces retain their original
height and unset flags. A buried treasure's one-cell box may
move vertically to the chest, and the canonical loaded
monument building has the native 58×23×58 extent and anchor.
Positive already-placed flags are retained, not drawn again.
Mixed, stale, malformed or rewritten piece graphs are refused.

This closes those remaining ordinary non-jigsaw Overworld
shape families in the already-decorated/LIGHT retained receipt.
It does not activate old placement, terrain, decoration,
original mob generation, arbitrary/custom/selected-pack data,
a live body or a new block entity provider. The existing
physical complete 17x17 start cut, exact reference map,
compare-before-write, light/section/empty-owner gates and
positive adapted old-jigsaw-only active preterrain/TERRAIN
scope remain unchanged.

## actual native generated, placed and loaded piece metadata

`native_retained_stock_scattered.calx` runs native stock
`create_structures` at Calx `0a957126` using the verified
official 26.4.1 assets and noise settings, old seed 20261110
and eligible fixed biomes. It sends every genuine generated
start through `reloaded_start`, `load_start`,
`create_references` and `beardifier_for`. For the four
scattered structures it also executes the real native
postProcess (over the same controlled uneven 3×3 terrain used
by the independent Java placement owner) and compares the
resulting canonical saved start/ref map. The monument loader
calls the actual native `monument_again`.

| old start | native settled change | FULL bytes | packet bytes |
| --- | --- | ---: | ---: |
| desert pyramid -19,-11 | HPos64, sunk to Y62, all 4 chests placed | 25,005 | 21,620 |
| jungle pyramid 15,8 | Y67, all 4 chest/trap flags set | 27,149 | 23,674 |
| swamp hut 10,17 | Y67, Witch and Cat flags set | 25,098 | 21,635 |
| buried treasure 11,-5 | chest box Y90 → Y65 | 22,860 | 19,577 |
| monument 6,7 | reloaded canonical building at Y39 | 22,940 | 19,571 |

The nine exact native piece states, their ordered reference
keys and absent density adapters produce a 2,287-byte
canonical transcript, SHA-256
`9445c6b8d8a7970f5beb150e945628b199cc6b9b91f0bcf9732a4c571af2ff05`.
The raw independent native witness SHA-256 is
`2be8c3a29d4fd3db190c6316979adff1b0d52277ee569e77779e6bee1a52ed8b`.

The saved stem is then put in the real physical Java stock
retained owner, using independently prepared settled old
stock terrain with the verified native start/ref metadata.
With a different current seed, all 20 marked/marker-free LIGHT
and INITIALIZE_LIGHT promotions preserve their complete FULL
body bytes and encoded chunk packet on cold MCA reopening.
All 288 neighboring slots per family remain unchanged (1,440
in total). Refusal controls include changed bounds/anchor,
wrong type/counter, unexpected own field, multiple pieces,
invalid settled height, wrong reference key, unbound loader,
selected-pack replacement and active old terrain proof.
The physical receipt intentionally contains no old block
entities or mobs, and the isolated actual placement check
compares metadata only, not a new native full file-layout
or block/entity admission proof.

Run `RetainedStockScatteredTest` with the existing verified
bundle, surface/carver/features/structure asset variables.
The optional raw native transcript is compared directly;
without it the canonical digest above is checked. The native
witness uses the checkout's `oracle/jars/server-26.4.1.jar`.
