# Exact aquifer material-box proof

Port the native terrain.calx box_uniform_or_max and box_voronoi_pruned logic
to the pinned ordinary Overworld/amplified aquifer. Only the known decoded
table fingerprint, matching dense material root, no explicit legacy
override, no external blender and bounded ordinary coordinates admit the
proof. The scalar nearest-cell route remains the fallback.

For inclusive boxes up to 4 x 8 x 4, first reuse equal uniform band
statuses. Otherwise take the union of overlapping bands' candidate
cells and the intersection common to every voxel. The minimum of the
intersection cells' maximum squared distances bounds every voxel's nearest
squared distance above. Only union cells with minimum squared distance
below that bound plus 70 can influence the scalar result: the second-cell
difference is below 25 before third-cell decisions, whose relative mark
threshold is below 45; fourth-cell marking requires difference below 45
from the first. Equality at the cutoff cannot enter these strict branches.

Uniform exact statuses permit a nonpositive density to produce their
fluid/air without pressure, except at the water-over-global-lava row.
For mixed statuses, y >= maximum active level + 5 makes every active cell
air and every unequal-height pressure gradient less than -2, so there is
no barrier adjustment or positive pressure. Equal heights contribute zero.
Positive density still means solid; the global-above and early-lava
branches retain their original order. The proof never supplies a mark; all
unresolved rows must use the original scalar and its exact mark.

## Direct validation

AquiferBoxProofTest compares all 2,625,018 voxels in 27,648 ordered and
randomly clipped boxes, both settings, four seeds, three horizontal sites
(including near +/-30 million). Varying nonpositive densities include
signed zero, the smallest negative float, near-zero, and larger
negative values. Positive densities retain solid material.

- 1,931,216 nonpositive voxels resolved, 216,522 scalar fallback.
- 443,213 uniform resolutions, 113,237 mixed-dry active resolutions.
- 2,077 geometrically uniform boxes could not be proven by equal uniform
  bands alone.
- 16,467 exact marked voxels, including four actual marked water-over-lava
  boundary voxels. An explicit uniform-water proof tests the conservative
  row fallback separately.
- Legacy override, external blender, nonadmitted settings, overlarge and
  outside boxes all fail closed without early callbacks.
- Pinned aggregate block/mark SHA-256:
  af311bfac45387069273d423cc56e961c920d907e0230b613dfe997e2e944108.
- Existing AquiferBandCacheTest: all 1,866,888 scalar block/mark queries,
  including exact blender callback trace and wide fallback, pass.

## Scoped direct timing

Run the standalone witness with --bench scalar 20 60 and --bench proof
20 60 using the same compiled classes, JVM, CPU affinity and alternating
process order. Each process reuses the same TerrainDensity graph but
creates a new aquifer per 16 x 384 x 16 tile sweep. Both modes visit the
same exact density pattern; proof mode resolves rows once. This is an
aquifer stress workload, not a terrain generation or TPS benchmark.

JDK 21, CPU 6, five alternating samples per variant, all ten aggregate
output hashes d00af417c205e60c. Medians for 60 sweeps:

| Metric | Scalar | Box proof |
| --- | ---: | ---: |
| Owner CPU ms | 196.154 | 174.990 |
| Elapsed ms | 421.294 | 383.468 |

CPU median decreased 10.79%, elapsed median 8.98%, but both sample ranges
overlap. Use the full integrated native terrain fixtures and separate
same-build measurements to judge terrain-level speed.

## integrated material path

A tile with a strictly negative widened main hull may admit RESOLVED only
if every row is proved by its local aquifer box; one unresolved row falls
back to original scalar density and marks. No synthetic density is stored.
The exact row states are written in the same contiguous material path, with
unknown cells retaining X/Z/descending-Y aquifer visits. Integrated 11
physical chunk hashes including 77 marks and all 83 sealed terrain cases
matched the pinned reference.

Paired long-warm (150 warm, 60 timed sweeps, 3 alternating forks),
CPU median 35.167 → 32.000 ms; wall median 35.697 → 32.630 ms,
about 8.6% relative wall, overlapping ranges (integrated-ab.json).
This is a scoped terrain observation, not TPS.
