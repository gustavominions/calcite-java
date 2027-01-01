# Native old-blended density volume runs

## Source and scope

This is an explicit reference lane, not a default change or a speed claim.
The existing ordinary stock early primitive proof remains the default.
Enable this candidate with `-Dcalcite.referenceNativeBlendedVolume=true`.

The previous early-terrain JFR recording contained 155 execution samples:
73 included `NoiseLattice.perlin`, 23 included
`DensityBlended.read/evaluate/inVolume`, and 31 included
`StockCaveDensity`. These are inclusive stack samples, not disjoint costs,
an allocation rate, or an expected percentage speedup. The current change
ports an actual bounded work owner within the confirmed hot stacks rather
than another permutation or result-cache variation.

Native source: Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0faa92327a95489169732761d34c24ce9a7`.

| Source | SHA-256 |
| --- | --- |
| src/worldgen/noise.calx | 8a0b595739ec022893b4de97d19493be79bc9b738515fc5e2a52a2eea8c31c54 |
| src/worldgen/noise_simd.calx | 7bbe41753be0c1542b4ae5605c2be25f038f7354f8a4a8e20e5e83d2a17a5321 |
| src/worldgen/density.calx | 30422cae1d0abb36f57abc5fbe6b790b229ead104be1527a36e83b826ad5f526 |

`Lattice.perlin_volume_scaled` and `perlin_vol_3d_small` prepare the
axis coordinates independently. The contiguous identical Y-lattice-cell
run shares its eight gradient XZ partial terms. Each Y position keeps the
original Y term, X/Y/Z interpolation order, and f32 accumulation. XZ and Y
coordinate multiplication/wrap/offset and smeared-Y adjustment remain
f64 before their existing f32 casts. Each octave retains original order,
frequency, amplitude and fudge; masks skip lanes rather than storing
zeros over a caller's existing values.

Native `compile_blended` creates the center clamp and Lerp between the
lower/upper octave stacks. The candidate computes the center volume, uses
its exact clipped f32 alpha for lower/upper masks, and preserves selection
and `a+alpha*(b-a)` rounding. It does not sample both branches when their
mask is empty.

The internal volume owner admits at most 16 x 384 x 16 with no signed
coordinate overflow; the public scalar point/volume semantics and all
existing admission/refusal controls remain unchanged. A caller-local
`DensityBlended.VolumeLoan` contains only one exact declared aligned
volume, lazily built on first use. An immutable shared noise object never
caches sampled results. In ClimateRouter the opt-in volume is owned only
by the existing stock early 5-grid corner scope of node 156, no bulk
context, and is restored at scope exit. Given, blended terrain, beard,
legacy, faces, nonmatching coordinates, other nodes and point routes
retain their existing fallback, as do unsupported detached volume shapes.
The detached reference adapter keeps its existing single-root admission.

## Exact correctness evidence

The pinned independently running native oracle adapter (binary SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`)
and the opt-in Java reference produced identical metadata and raw f32
blobs in nine single-root cases, 18 volumes, 11,997 values (47,988 bytes).
The ordered f32 byte stream SHA-256 is
`996540f7af2eb7bc65e6ba41af32ec5a869f7f02fcd6480b9d53fce8ecc821d4`.

Reproduction: each seed below uses independent single-root cases for
`minecraft:overworld/base_3d_noise`, `minecraft:nether/base_3d_noise`
and `minecraft:end/base_3d_noise` with legacy_random=false, cached=false,
one empty blob, no point operations. The volume tuples are
(width,height,depth,x,y,z,stepX,stepY,stepZ). Case index i is zero based.

| i | seed | bx | bz |
| --- | --- | --- | --- |
| 0 | 0 | -48 | 80 |
| 1 | 42 | 1200 | -1200 |
| 2 | 7691288805808601729 | 20096 | 20112 |

For each root, run `(5,49,5,bx,-64,bz,4,8,4)` and
`(3,9,4,-16777219+i,-80,33554427-i,7,16,5)`. The test
`calcite.world.NativeBlendedVolumeTest` recomputes this independently
recorded digest, verifies the scalar and two interleaved owned volumes
word by word, and checks foreign-volume refusal. It also verifies
27,251 scalar-volume words across seven models and four shapes, 11,879
untouched poison masked slots, 18 repeated Y lattice runs, caller-buffer
accumulation and bounded input refusals.

The final guard-tightened opt-in candidate passed these existing
source-derived tests, along with the direct volume test above:

- DensityBlendedSliceTest: 14 sealed cases/47,545 samples and two
  authored native cases/420 values.
- NativeEarlyAquiferTileProofTest: 5,760 native layer decisions/46,080
  rows, normalized SHA-256
  `7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`,
  720 omitted sky layers, 734,464 untouched poison solved slots,
  162,560 unknown raw f32 bits and 49 refusal controls.
- NativeOwnedDensityScratchTest: 84 whole native frames, 7,741,440
  states, 690,944 bytes, 36 raw frames/891,648 f32, poisoned context reuse.
- NativeGivenFillCrossTest: 14 actual native whole cuts, 140,664 packed
  words, 1,890 aquifer cells, 950,272 carve checks, 3,628 schedules, hash
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
- NativeStockGeneratedSectionsTest: nine columns, 98 sections, 401,408
  cells, 92,869 raw and 95,589 packet bytes, seven cold MCA.
- NativeSurfaceHandoffTest: 565,248 blocks, 4,608 heights, 8,832 biome
  cells, 505 marks, 781 actual structure-adapted and 4,307 carved.
- AquiferNearest12Test: 65,536 native SIMD quartets, 98,304 physical
  cold raw terrain states, hash
  `f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

The final guard suite contains these eight candidate runs and an
additional default native given-fill cross with the same exact native
digest. Preserved local log SHA-256
`ca6f5e9c44717ec7cefb4bc8c906b4ea13e38aa9c548e888467ba6ba34608b08`.

## Isolated comparison and decision

Six fresh JVMs, CPU 7, OpenJDK 21.0.13.1, fixed 500 MiB heap,
SerialGC, ActiveProcessorCount=1. Both lanes use the exact same
candidate classes, existing primitive early proof enabled, and old
post-density-only property disabled. A uses the usual primitive
default blended point route; B enables the new batched-volume lane.
Only the explicit blended volume flag varies. The previous
`NativeAquiferTileRowsTest bench` workload warms four 48-chunk batches
and measures three more. Check every measured batch outside timing.
All 18 measured batches match the complete block/height/mark stream
SHA-256 `c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | lane | median wall ms | median caller CPU ms | allocated bytes |
| ---: | :---: | ---: | ---: | ---: |
| 1 | A | 184.542 | 124.772 | 38,066,496 |
| 2 | B | 175.594 | 132.888 | 38,668,992 |
| 3 | B | 189.567 | 118.124 | 38,668,992 |
| 4 | A | 195.099 | 125.744 | 38,066,496 |
| 5 | A | 144.389 | 122.382 | 38,066,496 |
| 6 | B | 150.843 | 111.567 | 38,668,992 |

Median of fork medians: A/B wall 184.542/175.594 ms
(-4.85%); caller CPU 124.772/118.124 ms (-5.33%);
allocated bytes 38,066,496/38,668,992 (+1.58%).
Two of three interleaved pairs favor B on each time axis, but only
one favors B on both. This is insufficient alone for promotion.
Raw local benchmark JSON SHA-256
`90ac738ae45b8bf917c2e8d6b14da00baad370b1c78e3f3f16b46e6689c1bc6b`.

The independent raw two-frame adapter confirmation uses the pinned
native binary and official stock assets above, CPU 8, input cases
`amplified-origin` and `overworld-origin`, same 747 input bytes as
the earlier primitive comparison. Input SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`;
56,976 output binary bytes per two-frame sweep, SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`.
Each of nine fresh processes has 150 warmups and 60 measured sweeps,
order A/B/N/B/N/A/N/A/B, plus independent golden preflight and final
check. Java fixed heap 512 MiB, same classpath and assets,
only the new volume flag varies (primitive early lane true).
N is the pinned actual Calx adapter. Every native metadata object
and binary blob was compared after every warmup and measured sweep:
3,816 verified frames after six exact preflight frames.

| lane | p50 wall ms | p95 wall ms | median fork mean process CPU ms/sweep |
| --- | ---: | ---: | ---: |
| Calx N | 10.547 | 11.212 | 10.500 |
| Java primitive A | 29.794 | 46.568 | 32.000 |
| Java batched B | 29.622 | 51.123 | 32.500 |

B vs A: -0.58% p50, +9.78% p95, +1.56% process CPU.
Two of three paired fork medians favor B; only one CPU/p95 pair
favors B. The full raw adapter does not show a meaningful consistent
win. B remains an explicit source-reference lane; **do not enable by
default**. The primitive early default and original fallback flags
are unchanged. Raw local benchmark JSON SHA-256
`7b290b0759f36bf4da709b7b2da9c42fb4e0c5b4229481be61a3b39b38210ef8`.

This is useful native source ownership and correctness evidence,
not a claimed production performance improvement. No whole-server,
playability, GPU or external-provider claim follows from this work.
