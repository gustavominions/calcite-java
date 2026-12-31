# Stock amethyst geode volume and ordered active writes

The ordinary native `place_geode` box route in `src/worldgen/caves.calx`
evaluates an unsmeared normal noise volume, classifies its shell geometry
with `caves_fast.geode_classify_box_direct`, and packs active positions
with `geode_pack_active` in mutation order. Java previously evaluated
ordinary stock geodes point by point, despite the same conservative outer
box. This port keeps the native Z/X/Y volume and classifier data flow and
packs only actual active Z/Y/X ranks. It is not a Java reproduction of
the native SIMD instruction sequence.

Only the exact named `minecraft:amethyst_geode` configured definition in
the pinned SHA-verified FeatureFacts catalog, with that same facts owner
and existing detached stock held bodies, takes this route. Inline/equal,
retained, imposter, wide, foreign, shared, live, restricted-write, unusual
coordinate and unsupported-volume uses keep the original scalar path.
Native limits are at most 16 points, 64 per axis and 98,304 box cells.
Nonfinite range, insufficient existing expansion budget and unsupported
geometry retain scalar control. Each original full grid cell still
consumes its expansion check—even skipped cells; truncated-budget
failures keep the original mutation order. No new placement authority,
provider or feature shape is introduced.

The noise volume uses the existing unsmeared normal-noise layer/permutation
owner, retaining binary32 X/Y/Z gradient grouping and accumulation order.
The pure classifier computes the observed maximum noise margin, the
native coarse distance and point bounds, reuses Z and XZ squared
distances and preserves the double inverse-square-root sum order.
Packed active data contains its original box rank, shell kind and raw
double noise offset. Filling, crack and fluid scheduling, protected-block
checks, alternate choice, layer provider reads, budding, bud type/facing
and waterlogged state all execute in the original owner and order; the
classification itself does not read/write terrain or draw random numbers.
There is no batching of unverified noise state providers.

## Actual native proof

`stock_geode_volume_fixture.calx` exercises actual native
`Noise.eval_vol_unmasked`, native classifier/active pack and
`place_placed` with the authored stock configured amethyst geode.
Eight independent rectangular normal-noise volumes contain 115,572 raw
binary32 cells; Java also checks each against the scalar normal-noise
sample, then checks complete native classifier kind bytes and the ordered
active absolute coordinates, kinds and raw binary64 offsets.

Twelve actual authored nine-column placements cross signed chunk seams
over ordinary stone, protected bedrock, water rows and invalid air.
Nine produce geodes and three reject at the original invalid point
guard. Each native, Java stock-volume, and Java original inline scalar
path returns the same placement result and next RNG value, all 1,769,472
block states, every mark and scheduled queue in order; 246 budding
blocks and 219 scheduled fluid rows result. Exact full-grid expansion
consumption and insufficient-budget fallback are checked, along with
the existing shared/restricted, wide/imposter and unusual coordinate
admission controls.

The actual native and Java ordinary `Generator.full` equivalent at
Overworld seed 42, chunk (5,-1), structures disabled, contains 580 geode
shell cells. All 98,304 block IDs, 98,304 block biome IDs, heightmaps,
postprocessing, both scheduled queues, structures, block-entity rows,
DataVersion, Y position, LastUpdate and InhabitedTime match. Each native
and Java FULL raw body is physically written to Anvil and reopened
cold. Native 67,201 and Java 76,842 raw bytes are intentionally not
asserted equal: they include distinct lighting stages.

Native receipts:

- transcript 4,298 bytes, SHA-256
  `f03d314968f0cceff8bff767d06698369a444198949cf08ee4d111a31fbf35e5`
- physical FULL 67,201 bytes, SHA-256
  `c1c9cdb28ebc92e511d350eff64d9ccb9fb775241b5fc081d1e39f44bbf8449b`

Run `StockGeodeVolumeTest` with `CALCITE_TEST_PLAY_ASSETS` for the
bundled fixture and actual Java FULL output. Independently regenerate
the native receipt by copying the reference module into `src/test`,
compiling with the pinned Calx compiler, then running
`reproduce-stock-geode-volume.py --classpath <classes-and-resources>
--native <compiled-fixture> --assets <stock-assets>`. Its Java test
checks physical native and Java region reads, not solely bundled hashes.

## Scoped A/B

Each sample times nine actual deterministic authored stock geode placements
(including geometry, providers, region writes, crack and bud operations)
on independent equivalent fresh held bodies. Region setup and outcome
hashing are outside the timed interval. The scalar control is the same
configured definition via its equal inline fallback; stock candidate
takes the volume route. Every sample returns the same state, mark,
queue and RNG hash `b5ee3b1cc4b3d7f3`.

In the initial six-warmup, three-fork, five-pair measurement, pooled
wall was 92.359→61.401 ms and CPU 53.091→34.343 ms (11/15 each),
but one fork median regressed: wall 66.671→70.607 ms and CPU
35.363→39.737 ms. Allocation was 8,344,760→2,894,024 bytes (15/15).
A single predeclared stronger warmup confirmation, twenty alternating
warmups, then five alternating pairs in each of three fresh JDK21
processes pinned to CPU7 with a fixed 700 MiB heap, gave:

| scoped measure, pooled median | scalar | volume |
| --- | ---: | ---: |
| wall | 31.955 ms | 21.018 ms |
| thread CPU | 31.241 ms | 19.921 ms |
| thread allocation | 8,344,760 B | 2,894,024 B |

Every confirmation fork median favors volume. 14/15 wall pairs and all
15 CPU/allocation pairs favor volume: 1.52x wall, 1.57x CPU, 65.32%
fewer bytes for the **geode placement** scope. This supports the guarded
stock default, not a claim of whole-generation throughput, Calx-vs-Java
server runtime, cross-platform equivalence, or complete source revision
closure.
