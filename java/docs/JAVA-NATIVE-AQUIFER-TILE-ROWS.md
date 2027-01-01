# native ordinary aquifer tile rows

Calx `worldgen/terrain.calx` at `0a957126` (source SHA-256
`1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b`)
uses 4×8×4 already-sampled interpolation tile layers in the Overworld
family and classifies their nonpositive material together. Previously
Java retained only the per-voxel common-band shortcut, even for layers
where native `box_uniform_or_max` or `box_voronoi_pruned` proves the
same uniform fluid or dry bound for all possible nonpositive blocks.

The selected ordinary stock water aquifer now has an explicit
`-Dcalcite.referenceNativeAquiferTiles=true` comparison lane for that
source owner. The box proof uses the original neighborhood order and
common bands. For a mixed box the union contains at most 36 cells;
the best farthest distance m_box is computed only over the intersection
of every overlapping band's neighborhoods. A cell is active only if
its closest squared distance to the box is strictly less than m_box+70.
The original maximum fluid level and complete FluidStatus equality
then identify the native uniform or conservative dry result. Scratch
belongs only to the current aquifer; it is first acquired when the
union proof is needed.

Filled layers classify the same zero/nonzero and at-least-six
nonpositive cases, apply direct global/lava rows, retain native
water-over-lava scheduling and use the native max-level+5 dry bound.
Each unproven row and each individual mixed sign still takes the scalar
route. Positive density is always solid. The original x/z/top-down
writer and mark publication order remain intact. No raw density
samples, noise, shape, heightmap, carving lookup authority or seed
are replaced; no external receipt or provider is trusted. The
selected ordinary row owner requires unblended, nonlegacy, in-world
stock water aquifer, no supplied corners and no structure adjustment;
all other paths remain scalar.

## exact selected source evidence

Linux / OpenJDK 21, published Java base `69bd1c3`, actual native
Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`, official stock 26.4.1 assets.

- `NativeAquiferTileRowsTest`: 5,834 uniform and 1,078 mixed boxes across
  nine actual stock seed/preset signed chunks; 49,987 proven rows
  (44,080 air, 4,447 water, 1,460 lava), 5,309 scalar rows. All
  2,399,376 checks against an independently initialized scalar aquifer
  match both block and no-schedule state across negative and zero
  inputs. Off-bank and blended controls stay refused/unproven.
- `NativeFillReferenceTest`: 626,688 raw/reference block checks,
  20 ordered marks, 981 cells and 14,040 later carve lookups.
- `NativeGivenFillCrossTest`: generated receipt unchanged
  (`a54e988792a9f79ad076185cdb3dd9773e1e9d1374f92d33d16224930b857411`).
  Recompiled and executed the actual pinned
  `native_stock_fill_given.calx`, covering native fresh
  fill_noise_with_program/fill_given/same_fill and the later carving
  owner. The independent 3,801,144-byte native output
  `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`
  matches all 950,272 Java carve queries and 3,628 schedules in
  14 full cuts / 1,890 cells / 140,664 packed words on both the
  default and explicit row-proof lane.
- `NativeAquiferBandsTest`: 860,160 exact scalar queries / 5,032
  schedules; 588 uniform, 180 mixed and 69 dry-bound native bands.
- `NativeStockGeneratedSectionsTest`: nine actual native columns,
  98 sections / 401,408 cells, exact packet/disk/heights and seven
  cold MCA reopens.
- `NativeSurfaceHandoffTest`: 565,248 real stock surface/carver blocks,
  4,608 heights, 8,832 biome cells, 505 marks and 4,307 carved blocks;
  structure-adjusted route unchanged.
- `NativeOwnedDensityScratchTest`: 84 sealed native whole frames /
  7,741,440 states / 690,944 exact bytes and 36 raw frames /
  891,648 exact f32 at the explicit comparison lane.
- `CarversOracleTest` passes with the verified assets.
- `AquiferNearest12Test`: 65,536 native nearest quartets and
  98,304 cold physical terrain states SHA-256
  `f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

This completes the selected post-density native tile-row proof, not the
earlier native density-interval bounds/prove stage, actual GPU
execution, or a whole upstream functional revision. The ordinary default remains unchanged: the comparative measurement
below does not justify promoting this reference lane.

## isolated whole raw-fill measurement

Six fresh JVMs, same exact candidate classpath, property false (A)
versus true (B), CPU 7, OpenJDK 21.0.13.1, one active processor,
fixed 500 MiB heap / SerialGC, A/B/B/A/A/B. Each fork warms 48
complete stock chunks, then measures three batches of 48 chunks.
The hash is outside the timed interval and includes every block,
both heightmaps and ordered marks. All 18 measured batches have
identical SHA-256
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | mode | median wall ms | median thread CPU ms | median allocated bytes |
|---:|:---:|---:|---:|---:|
| 1 | A | 341.911 | 254.184 | 35,836,160 |
| 2 | B | 302.900 | 172.017 | 36,901,744 |
| 3 | B | 344.355 | 187.855 | 36,935,976 |
| 4 | A | 240.480 | 169.186 | 35,853,120 |
| 5 | A | 358.597 | 177.830 | 35,976,168 |
| 6 | B | 383.660 | 190.526 | 36,942,064 |

Median of the three fork medians is 341.911→344.355 ms wall
(+0.71%), 177.830→187.855 ms CPU (+5.64%), and
35,853,120→36,935,976 bytes (+3.02%). Only one of the three
adjacent pairs favors B in wall and CPU; allocations increase in
all three pairs. The remaining noise and startup/JIT variation
do not support a performance claim. Keep the source-accurate
comparison lane opt-in; do not promote it or present the result
as a server speedup. The native pre-density interval/proof stage
is not included in this measurement.
