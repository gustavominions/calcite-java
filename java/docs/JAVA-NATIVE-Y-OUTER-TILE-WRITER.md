# Native Y-outer stock tile material writer

The native Y-outer writer is selected by default only after
the existing guarded ordinary early fill actually produces its
proved rows. Set `-Dcalcite.referenceNativeTileWriter=false` to
select the prior column writer. Primitive early proof, cave volume,
former post-only and all unsupported routes retain their original
selection and admission controls. Isolated scoped results below
support promotion; no whole-server speed claim is made.

## Source owner

Pinned native Calcite
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`.

| Native source | SHA-256 |
| --- | --- |
| src/worldgen/terrain.calx | 1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b |
| src/worldgen/terrain_fast.calx | c3cbffebc841b4b62205de3b99613185a1f883ab387ae2952a9aec10f42a94a8 |

Native `terrain_fast.fill_tile_y_outer` prewrites each 4x4
physical row, skips known air, handles proved solid and uniform
rows, consumes sign-only densities, uses 16-bit heightmap need
masks, and scatters only unresolved aquifer work into stable
column order. The prior Java writer walked all blocks even
through rows whose material was already proved. It repeatedly
checked heightmaps and cleared the aquifer's mark state, and
invoked the substance method even for positive unknown blocks.

The new `StockTileWriter` ports the actual native Y-outer
material owner for the existing ordinary early fill. The
underlying public raw density, first tile, proof, row
classification, material IDs and Java physical array layout
are not modified. For each tile, trailing already-proved air
and other proved air rows need no writes or density reads.
A proved solid or fluid row writes four groups of four
contiguous entries in the Y/Z/X physical array. Mixed
sign-only rows still read each individual original f32 density
in its X/Z/Y part. An unknown positive point selects the
ordinary solid without an aquifer call; unknown nonpositive
points retain their original density and are deferred.

As in native, each tile has independent 16-bit floor and
surface needs. Scanning downward, each first eligible prewritten
material resolves its column; a homogeneous row resolves the
remaining need mask in one operation. When both masks are
retired the underground row loop performs no heightmap
checks. Later unresolved aquifer results may still raise
a previously found height, with the exact existing stock
solid/nonair predicates.

Native `aq_raw` stable scatter groups queue items by local
Z/X column, preserving descending y. Java uses bounded
fixed-stride per-column u16 Y offsets instead (height <=384,
at most 6,144 entries) and reuses the queue within a material
fill, or through the existing owned cohort scratch. This
retains the same queue order without a separate scatter
buffer. The existing TerrainAquifer.substance remains the
authority for unresolved points and learns its own cells
normally. There is no new band proof, nearest-12/pressure
math, `aq_try_fast` bypass, or native C-PT barrier authority.
Both the native ordered queue and final X/Z/Y-desc fluid
mark ordering are preserved (sorting the marks within each
section yields the same restricted order). The existing
last-block mark semantics remain intact.

The writer can be used only if the existing ordinary early
material path actually produced rows and the aquifer owns the
exact supplied density/position/Y cut. Bounds and buffers
are checked; proof-only absent slots are never read.
Given, blended, beard/custom, foreign, legacy, post-only,
unsupported shapes and explicit early=false remain on the
existing material writer. No wider provider or device
authority is introduced.

## Exact writer and native/cold regression

`NativeTileWriterTest` compares the writer with the original
independent scalar material loop over three actual stock
aquifer owners and padded signed cuts (384, 208 and 16
blocks). It exercises an air-only tile, proved solid/air/lava/
water, sign-only and ordinary unknown rows, signed zero,
split 192-high density parts, both height retirement phases,
ordered marks and subsequent real carve queries. Reuse the
same scratch across all three cuts.

Direct result: 180,224 physical padded states, 85,376 untouched
poison proved-density words, 35,072 sign-only slots, 23,472
deferred aquifer slots, 184 exact ordered marks, 4,428 identical
later carve queries, nine foreign owner/cut/row-buffer refusals.
These are controlled writer inputs compared against the
independent original material loop, not synthesized native
proof claims.

With the optional writer enabled:

- NativeEarlyAquiferTileProofTest: 5,760 decisions/46,080 rows,
  normalized SHA-256
  `7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`,
  720 sky-pruned layers, 734,464 untouched solved poison
  slots, 162,560 unknown exact raw f32 and 49 refusals. The
  original first-tile proof source remains unchanged.
- NativeOwnedDensityScratchTest: 84 whole native frames,
  7,741,440 states, 690,944 bytes, 36 raw frames/891,648 f32,
  independent poisoned context reuse.
- NativeGivenFillCrossTest: 14 actual native ordinary/given
  fills, 140,664 packed words, 1,890 cells, 950,272 native
  subsequent carve queries, 3,628 schedules, SHA
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
  Full blocks, heights, ordered marks and learned-bank carving
  agree. The default and writer-on/early-off routes also pass
  this independent cross.
- NativeStockGeneratedSectionsTest: nine columns, 98 sections,
  401,408 cells, 92,869 raw/95,589 packet bytes, zero wrong
  profiles, seven actual cold MCA reopens.
- NativeSurfaceHandoffTest: 565,248 blocks/4,608 heights/
  8,832 biome cells/505 marks; 781 actual structure-adapted
  and 4,307 carved blocks.
- AquiferNearest12Test: 65,536 exact native SIMD quartets,
  98,304 physical cold raw states, SHA-256
  `f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

The full local regression log SHA-256 is
`739c58ace0ea0f7d9113a61bfd034e999da557dd2382f7dee9f4e57714e0a5de`.
All nine runs passed. This is actual source ownership, native
binary and cold correctness evidence; no whole-server or full
upstream revision claim follows.


## Isolated long-warm broad comparison

Six fresh processes pinned to CPU 7, OpenJDK 21.0.13.1, 500 MiB
fixed heap, SerialGC, ActiveProcessorCount=1. Both lanes use the
same candidate classpath: primitive early proof true, promoted
masked cave volume true, former post-density and blended-volume
flags false. The only changed flag is the Y-outer writer (A
false, B true). The existing 48-chunk workload uses 30 identical
warmup batches per process, followed by three measured batches
(ABBAAB). Every complete block/height/mark hash is checked outside
the fill timer; all 180 warmup and 18 measured batches match
SHA-256 `c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.
Report main CPU, entire process CPU, allocation and warmup
separately. This is the same long-warm diagnostic harness as
the earlier cave-volume decision, not a changed terrain corpus.

| fork | lane | median wall ms | main CPU ms | process CPU ms | allocated bytes |
| ---: | :---: | ---: | ---: | ---: | ---: |
| 1 | A | 109.859 | 109.779 | 110 | 40,512,832 |
| 2 | B | 93.235 | 88.956 | 100 | 40,913,280 |
| 3 | B | 97.570 | 92.941 | 110 | 40,913,280 |
| 4 | A | 99.779 | 99.754 | 100 | 40,512,832 |
| 5 | A | 104.948 | 102.057 | 110 | 40,512,832 |
| 6 | B | 100.535 | 93.542 | 100 | 40,913,280 |

Median of fork medians:

| lane | wall ms | main CPU ms | process CPU ms | bytes |
| --- | ---: | ---: | ---: | ---: |
| A | 104.948 | 102.057 | 110 | 40,512,832 |
| B | 97.570 | 92.941 | 100 | 40,913,280 |
| difference | -7.03% | -8.93% | -9.09% | +0.99% |

All three paired forks favor B on wall and caller CPU, two
of three on total process CPU. Median measured GC zero for
both, compilation activity A5/B9ms; median caller runnable
wait A5.029/B4.904ms. Allocation increases by 400,448 bytes
per measured 48-chunk batch, not a memory reduction.

| warmup including construction/verification | median A | median B |
| --- | ---: | ---: |
| wall ms | 11,568.752 | 11,263.332 |
| process CPU ms | 11,560 | 11,230 |
| GC ms | 114 | 49 |
| compilation activity ms | 4,878 | 5,304 |

Warmup -2.64% wall and -2.85% process CPU, with +8.73%
compilation activity; not a separate cold-start guarantee.
Raw local broad benchmark JSON SHA-256
`2703bc6cd7ff4f746692b22aee4e3ae4d413d1f63fe4280df481080a782d7409`.

## Independent exact raw two-frame confirmation

Pinned actual Calx binary SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`,
same official stock assets, CPU 8, same two terrain cases
`amplified-origin`, `overworld-origin`. Input 747 bytes
SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
Output 56,976 binary bytes per two-frame sweep, SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`.
Nine fresh processes in order A/B/N/B/N/A/N/A/B, same candidate
classpath and fixed 512 MiB Java heap, only the Y-outer writer
flag varies. N is actual native Calx. Each process has 150
warmup and 60 measured sweeps plus initial and final checks.
Every native output metadata object and binary blob is
matched after every sweep: 3,816 verified frames, six exact
preflight frames.

| lane | p50 wall ms | p95 wall ms | median fork mean process CPU ms/sweep |
| --- | ---: | ---: | ---: |
| Calx N | 10.514 | 10.996 | 10.500 |
| Java cave default A | 27.529 | 41.189 | 28.833 |
| Java Y-outer B | 25.318 | 38.467 | 27.000 |

B improves p50 **8.03%**, p95 **6.61%**, process CPU **6.36%**.
All three interleaved pairs favor B on p50 and CPU; two of
three favor B on p95. Java remains 2.41x slower than Calx p50
on this scope. Raw local protocol JSON SHA-256
`cf6f9088f146e9ec994114772c5b784054abd5608e6a3ba25b7af4068d862c2c`.

The two independent sustained workloads agree on meaningful
wall/CPU improvement, supporting promotion only under the
existing ordinary early guard. Only the writer selection
flag default changed after measurement. The earlier ordinary
scalar fill remains available via explicit writer=false; old
post-only and early=false still bypass the writer. All source
and external authority guards remain unchanged.

After promotion the direct writer controls, native early proof,
84 whole/36 raw, 14 given-fill/950,272 subsequent carve,
seven cold MCA, surface/carver, and 98,304 raw physical cold
states all revalidated. Explicit writer=false, explicit
early=false and explicit post-only each also pass the same
14-cut native given-fill/carve witness. Promoted regression log
SHA-256 `45bc19e7c008cb485f8f949af3f3b624586964f498f9d1ef3a99769547a15793`.
