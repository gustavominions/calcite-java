# Native stock beardifier volume contribution reference

Native `worldgen.beardifier.Beardifier.add_to` clips the affected volume
and each rigid/junction support, builds one f32 contribution column in
original source order, and adds that completed column to the density
root. The old ordinary Java path sampled every rigid and junction again
for each voxel. The new bulk owner preserves the exact native support
bounds (including shifted ground and inverted support), original
rigid-then-junction addition order, and the one final addition to the
density root. The full 64-candidate native split is respected: the
larger candidate lane uses radial BURY/ENCAPSULATE clipping before
selecting the touched span, including the observable signed-zero
behavior in additive output. Thin and junction spans use the existing
second half of the native kernel; mixed beard-box and encapsulate
contributions keep the native f32 calculation order.

The bulk source is **explicit reference-only**. The package-private
`FreshWorldTerrain.generateBulkBeardReference` selects the typed
beardifier only for the existing verified fresh stock structure owner.
Ordinary `generate` and `decorationTerrain` both retain their original
scalar method references. Detached lambdas, retained/proven source
views, historical blended generation, given/reference sampling,
scalar callers and custom material routes remain on their existing
owner. A wrapping unsupported
volume refuses the bulk receipt before changing the supplied density
array. No structure selection, construction, world admission or
publication authority is added.

## Native evidence

- Pinned Calx `0a957126`, source SHA-256 of
  `src/worldgen/beardifier.calx`:
  `efd969b93b56fd78f3b7abe6b835f11f4520541d9cd66cc06b60e7f993045e22`;
  `src/worldgen/terrain.calx`:
  `1fbdaa2985886ef8d1c978b5844e3728e9056f0a7a0e6eb99d2b33959e00940b`.
- Compiler revision `d41d6e119a66983359184bdde464281da7c4debb`;
  executable SHA-256
  `644faefd21d0e62ad6f3457ae21c0319bfe0119723aaee58234d850f9b91bb57`.
- Stock JAR SHA-256
  `ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`.
- Nine actual native `fill/add_to` cases: 170,483 raw f32 filled
  values and 170,483 seeded additive values, all exact. Inputs include
  every adjustment, mixed and inverted ground support, more than 64
  rigid and junction candidates, stepped volumes, 512-point tall
  columns, disjoint/empty support, signed zero, and signed world-edge
  coordinates. Existing scalar `value` also agrees with the native
  zero-initialized outputs.
- Two native `fill_bearded` pre-surface receipts: 163,840 states, both
  WG heightmaps and ordered fluid marks match the actual Java bulk
  and original scalar paths. The nether receipt contains the known
  `(-192,55,-1) .. (-191,58,1)` fossil rigid. Native's detached
  `read_shape` rig hardcodes stone; its initial comparison against
  Java's ordinary netherrack fill had 29,752 material-ID differences.
  The fixture now explicitly binds the same stock material inputs
  (netherrack in the Nether, stone in the Overworld) using native
  `StateCodec`. This is a material-normalized detached native
  pre-surface comparison, not a claim of complete Nether generator
  equivalence. Production material selection is unchanged. Both
  terrain columns are physically written and cold-reopened.
- Raw volume/terrain fixture SHA-256
  `997312a8e3fa2c1d973198d69bb753638911ceca7f22d41123b890eeaddd8dbb`;
  deterministic gzip SHA-256
  `49d0879809d16bd634f927e6f17a9a4bb67b9960a045d55220beac181d849444`.
- Existing `StructureBeardifierTest` (392,574 direct native f32 values,
  13,824 junction kernel entries, 1,040 genuinely adapted blocks and
  physical cold 98,304 states) passes. `NativeSurfaceHandoffTest`
  passes 565,248 block comparisons, 4,608 heights, 8,832 quart
  values, ordered 505 marks, 781 actual nether fossil-adapted
  blocks and 4,307 carved blocks against the existing scalar CPU
  reference.

## Genuine stock fossil FULL, beyond the detached fixture

A separate native fixture uses the actual scheduler
`Generator.full(-12,0)` with seed 42, the explicit Nether multi-noise
biome source, native stock structures, and dimension bounds 0..255.
It calls `ChunkData.generated_for_save` and writes/reopens the
generated FULL body through native RegionStorage. The companion Java
test compares the explicit bulk fresh surface/carver reference against the original
scalar owner, then runs the existing complete scalar-default
`StockWorldGeneration` fresh cohort, its real fossil structure metadata
and `FreshStockLighting.finishStorage`; it writes and reopens the
resulting FULL MCA. This is not a constructed
or inferred empty structure result.

- Native FULL SHA-256:
  `b7cf976429f5fe73721db0318fb2a653049289cdc190dd73c3928b870eaebdf5`
  (34,440 bytes); gzip fixture:
  `3ce1a2b7cd873ceb2f2bbbf177ce8af41a76e9ffeb36834352fa3922cf0a7525`.
- Initial bulk candidate and final restored scalar-default Java
  physical cold FULL are **byte-identical**: 52,621 bytes, SHA-256
  `3eb90fbaecb1dbed4c02af78133d8e3b737521a573b28917b96bdc8ff5051ffe`.
  The final reference check also compares explicit bulk versus default
  scalar fresh surface/carver: 65,536 equal states, quart palettes,
  ordered fluid marks, WG heights and structure metadata.
- **65,536/65,536 blocks and 65,536/65,536 block-biome cells exact**,
  all four live heightmaps exact, actual native/Java fossil
  starts/references metadata exact. The native fixture is unlit and
  Java's physical body is lit, so different raw root bytes are
  expected; no exact light-stage or whole-root binary claim is made.
- Native generator/scheduler source hashes respectively
  `0daebc74525b71ae7d4388ec07633a52607d7d97ad6f9115464ac81ccc20164a` and
  `80fa8a0de794f9bc9756af17aada6b451894a3d8d3861214813b71ed7d7e1b26`.
- Reproduce either fixture from the pinned native checkout:
  `python3 java/tools/reference/reproduce-stock-beard-volume.py volume|full . /path/to/pinned-calx /path/to/server-26.4.1.jar`.
  `StockBeardFossilFullTest` runs the full Java production+physical
  comparison; `--emit PATH` followed by `--compare PATH` separates
  the independent native build from the expensive Java cohort without
  regenerating it.

## Scoped Java-vs-Java A/B

Six fresh Java 21.0.13.1 JVM forks, CPU5, SerialGC, 512 MiB,
scalar/bulk/bulk/scalar/scalar/bulk order, three warmups and five
measured rounds. All input f32 outputs and both complete stock
pre-surface fill bodies were validated outside the timed lanes; all
90 timed checksums agree. The stock-volume stage repeats the three
actual clamped stock density parts 20 times, the stress stage repeats
all nine native volume scenarios twice, and the base-fill stage runs
both actual material-normalized stock pre-surface fills once.

Median of per-fork medians:

| Stage | Scalar wall ms | Bulk wall ms | Scalar CPU ms | Bulk CPU ms | Scalar allocated B | Bulk allocated B |
|---|---:|---:|---:|---:|---:|---:|
| Actual stock bearded volumes | 159.6255 | 33.1242 | 50.1266 | 12.2618 | 50,085,488 | 10,549,328 |
| Native volume stress | 120.4382 | 26.9286 | 51.3313 | 6.7503 | 15,389,232 | 1,424,080 |
| Two actual stock base fills | 34.0253 | 53.5417 | 12.3376 | 11.5464 | 3,343,080 | 1,366,576 |

The density contribution itself is 4.09× faster in CPU for the stock
parts and 7.60× for stress. Complete base-fill CPU improves 6.41%
(two of three pair medians favorable), allocations decrease 59.12%,
but wall time is mixed and its median is worse by 57.36% under strong
shared-VM co-tenancy. The component speedup is not a claim about the
entire generator or a server tick. The component/base-fill timings were obtained on the initial
bulk-enabled candidate. Full-base wall regression and mixed CPU wins
do not justify changing generation defaults. The final code retains
the native bulk source as an explicit reference lane only; the default
fresh generation remains scalar. No timing rerun or new speed claim
is made after the selection-only change.

Raw data:
[native-stock-beard-volume-java-ab.tsv](evidence/native-stock-beard-volume-java-ab.tsv).
Runner: `BenchmarkStockBeardVolume scalar|bulk`.
