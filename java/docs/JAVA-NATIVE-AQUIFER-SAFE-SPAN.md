# Native aquifer safe vertical span

Explicit reference lane `-Dcalcite.referenceNativeAquiferSpan=true`.
The default and earlier measured terrain owners are unchanged.
No production speed claim; the measured lane decision below
keeps the exact reference optional.

## Source owner and exact boundary

Pinned Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0faa92327a95489169732761d34c24ce9a7`.

| Native source | SHA-256 |
| --- | --- |
| src/worldgen/terrain.calx | 1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b |
| src/worldgen/terrain_fast.calx | c3cbffebc841b4b62205de3b99613185a1f883ab387ae2952a9aec10f42a94a8 |

Native `Aquifer.substance` and `aquifer_fill_tile` keep the exact
last-column `safe_span`. The previous Java aquifer repeated its
band and nearest-12 work at every unresolved nonpositive block.
The native span is not an arbitrary sampled-result cache: it
means the full signed fluid status is proved at every Y in a
bounded descending range with no fluid scheduling, regardless
of the exact nonpositive density. Positive density always
selects the solid first, before consulting the span.

The port preserves each native span-producing branch:

- Already-known identical uniform-band status may continue down
  contiguous known identical bands, constrained to the lava guard;
  a newly classified band stays within its own Y band.
- A known/new nonuniform band above its maximum level +5 proves
  dry air only in that band's permitted Y range.
- A nearest cell with gap >=45 over every competitor permits its
  status, and nearest-cell dry air with gap >=25 permits an air
  span above that cell's level.
- Equal-status nearest pair with gap >=25 between the first two
  and >=45 to all other competitors gives a status span only
  under the native two-cell dominance condition.
- For the closer pair, both dry at level +5 and diff23 >=25,
  or both identical status and diff23 >=45, use the exact
  native pre-barrier branches.
- Water spans at the lower guard retain the source's
  water-over-lava scheduling fence. Cases where fluid flow
  may be marked do not publish a safe span.

The distance proof is integer-exact. On descending by s,
the squared Y terms cancel between candidates, leaving an
affine difference. Use the native conservative `RECIP_2DY`
floor table (65536/(2*dy)) with the original integer thresholds
and endpoint restrictions. Distances are recovered from the
already-packed Java nearest keys (before their tie component);
no new noise precision, approximate barrier or permutation.
The three pure helper forms retain the native one-cell,
equal-two-cell and dry-two-cell computations.

The source span is one instance-owned rectangle with the same
X,Z and inclusive Y endpoints; it cannot authorize an unrelated
location. Enable only an unblended, nonlegacy stock water aquifer
with existing bounded bands, actual 16x16 cut and no supplied
cell bank. Each query must be inside the original X/Z/Y cut;
the stored lower endpoint is clipped to that cut. No cross-owner
or persistent global result storage. The retained same-cut
aquifer may reuse spans in ordinary material and subsequent
carve calls. Nonchunk, legacy, blended, supplied or outside-cut
queries keep the existing path. There is no native C-PT barrier,
GPU or provider admission.

## Direct actual native trace

Reproduce with the supplied
`java/tools/reference/native_safe_span_trace.calx` fixture
built against the exact pinned native sources and compiler,
using the hash-verified official 26.4.1 stock bundle at
`oracle/jars/server-26.4.1.jar`. The fixture obtains the
actual learned aquifer from `fill_noise_with_program` and
then calls `carved` at density zero, inspecting the actual
native `safe_span` after each query. It does not fabricate
intervals or modify the native implementation.

Three stock presets (overworld, amplified, large_biomes),
each of three seed/chunk cases:

| seed | cx | cz |
| --- | ---: | ---: |
| 0 | -3 | 5 |
| 42 | 75 | -75 |
| 7691288805808601729 | 1256 | 1257 |

For each case take local x,z in 0,5,10,15 in X/Z order, and
y from 319 down to -64. There are 55,296 real native results,
398 flow marks. Each record has seven little-endian u32 words:
state with schedule in bit 31, then safe x,z,y_lo,y_hi,level,
fluid. Total 1,548,288 bytes, SHA-256
`e2541c86f06fc9a07ec28ab8be6a238076b3c32350eeb7fa458196029b7f0f55`.
Native trace binary SHA-256
`65f6583257aa5561d5361c6c51937ce0313c8f4d70d7555e501827f64973b813`.
Fixture source SHA-256
`e8a1643de697cefd1f94e5fae42d86adef29a0f222fc8e9e3e4b7d22f40b44c4`.
The observed consecutive native trace contains 1,568 changed
nonempty spans and 15,167 hits. A native hit was checked to retain
the proved state and no mark.

The normalized stream of state+schedule words alone SHA-256
`d3333efe8187aaa11358252bcfc3220e9d610731ce03173f5100d8760fd72a46`.
`NativeAquiferSpanTest` compares Java's fresh independent
stock aquifer owners to this actual native learned trace across
all 55,296 states/398 marks, and checks every Java hit against
the stored span. The candidate created 1,746 spans and reused
14,927 hits. Span creation counts differ because learning
histories differ, not because native trace endpoints have been
claimed to match exactly. The default creates zero spans/hits
and matches the same native state/mark hash. Also test positive
density before every query, foreign-coordinate fence and four
actual excluded owner types: nonchunk, legacy, blended and
supplied cell bank. None acquire a span.

Independent integer geometry test: 65,536 bounded 12-neighbour
layouts exercise 123,714 conservative nonzero spans and check
6,420,266 distance-margin inequalities at every admitted Y
offset, including both pair branches. This is mathematical
proof checking in addition to actual native output evidence.

## Full native and physical cold regression

The opted-in candidate passes all existing guarded regressions:
- NativeTileWriterTest: 180,224 padded physical states, 184
  flow marks, 4,428 subsequent carve queries, 9 refusals.
- NativeEarlyAquiferTileProofTest: 5,760 native layer decisions/
  46,080 rows, 720 sky-pruned layers, 734,464 poison untouched
  solved words, 162,560 unknown raw f32, 49 refusal controls,
  normalized SHA
  `7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`.
- NativeOwnedDensityScratchTest: 84 whole native frames,
  7,741,440 states/690,944 bytes; 36 raw frames/891,648 f32.
- NativeGivenFillCrossTest: 14 native ordinary/given fills,
  140,664 words/1,890 cells, 950,272 subsequent carve queries,
  3,628 exact schedules, SHA
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
  Default also exact.
- NativeStockGeneratedSectionsTest: 9 columns/98 sections/
  401,408 cells, 92,869 raw and 95,589 packet bytes, seven
  actual cold MCA reopens, zero mismatches.
- NativeSurfaceHandoffTest: 565,248 blocks, 4,608 heights,
  8,832 biome cells, 505 marks, 781 actual structure-adapted
  and 4,307 carved.
- AquiferNearest12Test: 65,536 exact native SIMD quartets and
  98,304 physical cold raw states, SHA
  `f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

The native direct trace and source owner establish correctness.
No whole-server or whole upstream revision claim follows.

Local regressions.log SHA-256 `be7f00e5b21b702f19d672c3b43701bf5956105ffaa310cc68dda08051db5ceb`.

Local excluded-owner-regressions.log SHA-256 `dfe0f8081faa197893e9000cc5fd30c3ac46b1c05fe39d84b77cd74c26cad66d`.


## Isolated long-warm decision

CPU 7, OpenJDK 21.0.13.1, fixed 500 MiB heap, SerialGC,
ActiveProcessorCount=1; six fresh processes ABBAAB. Both Java
lanes use the same candidate classpath and already promoted
primitive early, cave and Y-outer writer flags; blended and
former post-only flags are false. Only the aquifer span flag
differs. The existing 48-chunk workload warms 30 full batches
and measures three per process, with all 180 warmup and 18
measured outputs checked against complete states/height/mark
SHA-256 `c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | lane | median wall ms | main CPU ms | process CPU ms | allocated bytes |
| ---: | :---: | ---: | ---: | ---: | ---: |
| 1 | A | 96.197 | 92.269 | 100 | 40,914,816 |
| 2 | B | 94.833 | 90.395 | 100 | 40,914,816 |
| 3 | B | 93.900 | 90.399 | 90 | 40,914,816 |
| 4 | A | 98.206 | 91.440 | 100 | 40,914,816 |
| 5 | A | 92.748 | 88.814 | 100 | 40,914,816 |
| 6 | B | 100.221 | 95.590 | 100 | 40,914,816 |

Median of fork medians: A/B wall 96.197/94.833ms (-1.42%),
main CPU91.440/90.399ms (-1.14%), entire process CPU100/100ms,
allocation40,914,816/40,914,816 bytes. Only two of three
pairs favor B on wall and main CPU; process CPU is unchanged
at the aggregate median. Measured median GC zero for both.
Warmup wall11,275.022/11,473.649ms (+1.76%), process CPU
11,220/11,430ms (+1.87%). This is not a robust meaningful
improvement and does not justify another timed raw adapter
run or promotion. Retain the exact explicit native reference.

Local benchmark JSON SHA-256
`d835f5b74b868d95f5fec4e635405e6b5b8b4d824de895aa4e2e169af8eca4d1`.
