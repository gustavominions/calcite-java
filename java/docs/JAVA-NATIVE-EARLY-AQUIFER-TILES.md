# native bounds before ordinary aquifer tile fill

This document records the original **object-bound** reference lane
and its failed performance acceptance. The later JFR-driven native
primitive bound memo is separately measured and enabled for the
same guarded ordinary stock path; see
[JAVA-NATIVE-PRIMITIVE-TILE-BOUNDS.md](JAVA-NATIVE-PRIMITIVE-TILE-BOUNDS.md).
The historical timings below are not measurements of the primitive
default.

Calx `0a957126` uses `terrain.fill_noise_impl` and `prove`
after the first 4×8×4 tile fills and retains its actual interpolation
corner grids. This proves the solid and uniform/sky layers of the
other 15 tiles **before** evaluating their final densities. The
preceding Java native tile-row comparison proved only the material
after each density was already evaluated; its isolated timed test
did not justify a default change.

The selected stock five-grid Overworld graph now has an explicit
`-Dcalcite.referenceNativeEarlyAquiferTiles=true` material-only
comparison lane. It retains one complete bounded active-volume
corner lattice through the first raw tile, native aligned eight
f32 corner hulls, double squeeze, range choice, abs/max, multiply,
add/min bounds and `widen_pair` at the original arithmetic
boundaries. Native `±0.0001` margin determines candidate layers;
a missing first-tile noodle grid remains unbounded. Positive
layers are solid. Negative layers must be above the aquifer or
pass its exact native uniform box proof, with both lava-adjacent
lower heights excluded. No negative density is fabricated to
force an aquifer answer.

Unknown tile holes take the existing exact sampled f32 expression.
The existing two 192-block segment arrays are storage only;
the original full public volume limit and individual raw-volume
outputs are unchanged. Proved words remain unwritten and the
ordinary writer never reads them. The selected ordinary stock
material consumer keeps the original column/descending-Y order,
heightmaps and ordered fluid marks. The remaining actually filled
rows still use the preceding native D310 post-density row owner.

The source requires the same live density/aquifer owner, exact
chunk and original low bound, bounded active prefix, modern
authenticated stock graph, water aquifer with complete boxed
coordinates, no blend/beard/given/corner-face receipt, valid
bounded caller storage. Other paths stay unchanged. No external
provider, device, ticket, terrain source authority or global
cache is added. The ordinary default remains scalar: the isolated full raw-fill
measurement below does not justify promotion.

## independent native layer trace

Native Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`, verified stock 26.4.1
bundle. Exact native `terrain.calx` SHA-256
`1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b`.
The offline diagnostic inserts only a println after each original
`prove` decision in a disposable exact native archive, calling
actual `fill_noise_with_program` on the nine stock preset/seed
chunks. No original native function logic is replaced. Reproduce:

```sh
python3 java/tools/reproduce-native-early-tile-proof.py   PINNED_NATIVE_CHECKOUT CALX_EXECUTABLE LOCAL_VERIFIED_SERVER_JAR TRACE.tsv
```

Native trace: 100,063 bytes / 5,769 lines, SHA-256
`81a16f4757a91ff5651ba06855035b278ef3f27ad2b430725556d077cfc8a1a5`.
9 case headers / 5,760 active layer decisions:
1,326 solid, 820 unknown, 422 uniform, 3,192 sky.
All 5,760 classifications and 46,080 per-Y material row decisions
match the Java port exactly, including the native uniform level
and fluid and seven below-sea sky-water rows. Normalized 434,135-byte
stream SHA-256
`7ff2899f14e291c2ec8a0ec569e845c1bdd09b8d527b47b8b48d51dc7a80fbb7`.
The Java test's full direct requested extent covers 720 additional
layers already omitted by native pre_sky_top; all 720 are proven air.

`NativeEarlyAquiferTileProofTest` checks that native normalized
digest without requiring native assets. Three signed partial cuts
also exercise the same owner. In the 12 cuts, 1,404 solid and 4,334
negative layers are proved, 1,270 filled; 734,464 solved slots
remain poison/unwritten and match the independent scalar
block/no-schedule result, 162,560 unknown positions keep every
f32 bit. First-tile and 49 foreign owner/cut/shape/blended controls
remain unchanged/refused, including unchanged buffers on refusal.

## whole material and cold results

Linux / OpenJDK 21, explicit early comparison lane:

- actual native 14 stock given/fresh CPU fills, 140,664 packed
  words, 1,890 cells and all 950,272 subsequent carve positions /
  3,628 schedules; the original 3,801,144-byte native stream
  SHA-256 `846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`
  is exact on the early lane and the unchanged default.
- `NativeOwnedDensityScratchTest`: 84 full native frames /
  7,741,440 states / 690,944 exact bytes, 36 public raw frames /
  891,648 f32 words exact, including poisoned reused buffers.
- `NativeFillReferenceTest`: 626,688 raw/reference states,
  20 ordered marks, 981 cells and 14,040 later carve queries.
- `NativeStockGeneratedSectionsTest`: 98 sections / 401,408
  native cells, exact packet/disk/heights, seven cold MCA reopens.
- `NativeSurfaceHandoffTest`: 565,248 stock surface/carver
  blocks, 4,608 heights, 8,832 biome cells, 505 marks, 781
  structure-adapted and 4,307 carved cells.
- `AquiferNearest12Test`: 65,536 native nearest quartets and
  98,304 exact physical cold terrain states SHA-256
  `f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`.

This is the selected ordinary CPU pre-density proof, not actual
GPU execution, general provider generation, whole upstream
revision closure or whole-server performance. The exact isolated timing is recorded below.

## isolated raw fill decision

The existing `NativeAquiferTileRowsTest bench` harness used the
same complete candidate classpath with the legacy post-density
comparison property off in both modes. A has the early property
false, B true. Linux / OpenJDK 21.0.13.1, CPU 7, one active
processor, fixed 500 MiB heap / SerialGC, six fresh JVMs in
A/B/B/A/A/B order. Each warms 48 stock chunks; three measured
batches of 48 complete raw chunk fills follow. Output hashing is
outside timing. All 18 batches produced exact complete states,
heightmaps and ordered mark SHA-256
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | mode | median wall ms | median thread CPU ms | median allocated bytes |
|---:|:---:|---:|---:|---:|
| 1 | A | 315.732 | 241.715 | 35,853,888 |
| 2 | B | 356.320 | 169.319 | 43,909,416 |
| 3 | B | 352.234 | 154.356 | 43,909,248 |
| 4 | A | 292.562 | 177.552 | 35,894,848 |
| 5 | A | 320.302 | 176.185 | 35,937,296 |
| 6 | B | 405.926 | 177.319 | 43,909,096 |

Median of the three fork medians: wall 315.732→356.320 ms
(+12.86%); CPU 177.552→169.319 ms (-4.64%); allocation
35,894,848→43,909,248 bytes (+22.33%). All three adjacent paired
wall comparisons favor A; two favor B on thread CPU. All three
pairs allocate more in B. Although native layer decisions are
exact and the unknown f32 workload is smaller, this does not
support an ordinary raw-fill speedup. Keep the early lane explicit
for source parity only. Native's primitive bounds scratch layout
is a separate remaining engineering opportunity; no savings for
it are asserted here.
