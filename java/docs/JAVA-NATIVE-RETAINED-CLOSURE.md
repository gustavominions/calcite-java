# bounded native retained dependency closure

Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`, official 26.4.1.
Stock nearest-source Overworld seed 0, structures disabled, requested
missing FULL (6,1).

Previously the native-shaped schedule still required the same mutable
TERRAIN set as an all-fresh cut. A saved FULL may eliminate its own
decoration and all dependencies unique to that decoration. Requiring the
all-fresh set was incorrect even if the physical input was a valid existing
stock source. The retained source owner now derives the actual closure
from the native scheduler; it proves that actual mutable jobs are a subset
of the already admitted all-fresh baseline, every decoration has its actual
3x3 terrain prerequisites, and all nine output cells still have their
ordinary fresh final owner. A supplied source is assigned its actual
role:

* TERRAIN: saved READ plus read-only imposter terrain, never re-decorated;
* READ: actual saved quarts needed by adjacent fresh terrain, no imposter
  body or section-write authority;
* NONE: observed physical FULL seed only, no materialization or effects.

There is no arbitrary input cap of two. The input set is bounded by the
existing cold dependency baseline minus the nine output positions (216
positions in this case), the existing actual stock FULL profile, and a
64 MiB budget for exact retained raw image receipts. The exclusive physical
look still refuses any unsupplied occupied slot in its existing radius;
every physical seed, including READ-only/NONE, is compared before an actual
event claim under one physical source-span proof. The same global immutable
event can only write actual TERRAIN targets. Held owners maintain exact
version/document chains. Pending owners validate all ordered dry, opaque,
height/light/BE/POI-neutral transitions against their original saved
palettes plus an already accepted sparse prefix **before** claiming the
event, not just at later arrival. This proof installs no body, makes no
ticket, and writes no MCA. Only an accepted event advances the pending
prefix. Normal arrival still re-proves the physical source and actual body
before applying the accepted effects. Existing center absence, sidecar,
owner/permit, replay/pregen, reservation and final publication CAS remain.

## native witness

The existing `native_stock_retained_multi.calx` independently generated
each of the additional five current FULL sources without retained inputs.
The new `native_stock_retained_closure.calx` reads all seven actual files
through native Scheduler and Worker; it captures every source PEEK, actual
READ quart grid, imposter TERRAIN, native job and ordered effect, and the
native generated FULL/light/complete packet. The prior A positive control
(32 existing granite cells changed to stone) is unchanged; other images are
untouched native-generated FULLs.

| physical input | native role | unique native effect positions | actual mutations |
| -- | -- | --: | --: |
| (3,1) | TERRAIN | 651 | 32 |
| (4,1) | TERRAIN | 568 | 27 |
| (4,0) | TERRAIN | 1,197 | 383 |
| (8,1) | TERRAIN | 969 | 97 |
| (8,2) | TERRAIN | 562 | 36 |
| (12,5) | READ | 0 | 0 |
| (12,6) | NONE | 0 | 0 |

Native and Java match **388 job positions**, six READs (1,536 quarts
each), 207 actual TERRAIN (18 pruned from 225), 79 actual decorations (15
pruned from 94), and all 4,167 exact native ordered section tuples; Java
performs 315 actual cursor advances. The native E stream is 77,504 bytes,
SHA-256 `468767f63f211032c974f866b6f000b94ac66286960109be5f2ed0bc3d813702`.
The native center is 50,357 raw / 44,324 live-wire / 44,321 cold-wire bytes,
matching the earlier native center independently:
`6a8022ae81ea9e561299375672b09a3fe2af3dfabf0cb712e0ae25c9812715d9`,
`e78fbfe945c44fd87aeb4a7a53b61838b5742927fd77f1c01a87a3489d08611d`,
`d1ce1e0fb75b363e4c9de266e42c048fdd3081af18870d7b68f9297897a0bebe`.

`StockRetainedClosureTest` proves actual role/order/quart/effect/FINISH
equivalence. `StockRetainedClosureProductionTest` exercises the normal
asynchronous requested FULL with two held terrain sources, three pending
terrain sources, one READ-only and one NONE source. All 575 actual live
mutations agree with applying the native ordered stream to the original
physical palettes. There are no eager source saves, fabricated source
demands, generated receipts on retained bodies or generated block-edit
notices. Ordinary inhabited saves and subsequent normal reload verify all
eight physical MCA slots and retained final positions. Both omitted
READ-only/NONE and a physically changed NONE input are refused. The earlier
two-body stale-mixed-barrier test preserves its exact native first nonempty
event injection under the combined source-set proof, and remains green.

This new witness establishes the exact pruned native closure and center
FULL/packet, native effect order across all five actual bodies, and physical
later/cold source sections for all seven inputs. Native complete per-source
raw/live/cold packet equality remains independently shown for the
previous two-source owner; this seven-source witness does not claim a
new native packet encoding comparison for every retained source. It does
not authorize structures-enabled, preterrain/retrogen, custom registries,
unverified physical seeds, altered lighting/POI/BE authority, arbitrary
providers or official whole-server playability.
