# Native bulk sky-source seed pass

The native `Engine.propagate_light_sources` / `push_sky_column` in
`src/world/light.calx` snapshots 324 lowest sky sources once per held
column. It marks full sections or complete Y planes before filling the
remaining individual sources. A section entirely above the surrounding
sources doesn't need any new FIFO spread entries. When each interior
source is strictly below that section, only the 60 border columns
might need an entry. The remaining cases preserve native Z/X order,
descending Y, exact directional mask and early termination below
the last source.

The Java package-local candidate ports that same algorithm on the
existing `NibbleLayer` owner, preserving explicit zeros, old indirect
light and all bytes below the direct source. The existing scalar
owner remains the default and the reference. This candidate is not
a change to the lighting topology, propagation work, save formats,
chunk admission, persistence ordering or caller lifetime. Native Dial
pruning and useful-source heuristics are outside this FIFO-only port.

## Exact proof

Pinned native world revision `0a957126`, verified compiler
`ff3db0fa`. Source hashes:

- `src/world/light.calx`:
  `8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196`
- `src/protocol/play.calx`:
  `f68171fa2b6f0a7522d7b92484a6e2f94b3027f956f4a0bc50d332d8d11cb366`

The actual native test uses `Light.new`, `LightChunks`, native
`propagate_light_sources`, `run`, packet data and saved data. Its
three ordinary 3x3 source cohorts span four Anvil regions around
chunk (-32,0). Each spans the full 24-stock-section height, with
all-open, low interior/high adjacent roof, and varied solid, partial,
glass and water columns. Inputs include explicit zero, uniform and
asymmetric dense saved layers. First five, next four and repeated
center propagation are separate cuts. Native `saved_data` is encoded
without its implicit empty masks only when compared to the cold
Anvil representation; all live packet masks and bytes are untouched.

Java constructs actual initial FULL Anvil documents, writes them,
reopens them with the existing saved lighting feed and then runs the
same three phases for both scalar and native candidates. It uses
the existing projection owner, physically saves all nine columns per
scene and reopens them. It compares complete live and cold packet
light images and drained entries. The 27 cold columns per variant
retain their block/biome palettes and fixture marker.

| Scene | Initialize | First 5 | Next 4 | Repeat center |
|---|---:|---:|---:|---:|
| all-open | 0 | 12175 | 9304 | 1 |
| adjacent roofs | 0 | 201435 | 44729 | 10892 |
| mixed terrain | 0 | 316078 | 147715 | 22155 |

All three independent byte sequences (actual native engine, Java
scalar and Java native seed candidate) are exactly equal: 3,650,903
bytes, SHA-256
`67171e340dacae31d6d31d49a01734273d62ade0af00e8dbe622608f6ecea330`.
The actual native stdout is recorded in
`evidence/native-bulk-sky-seed.txt` with SHA-256
`7db6c8a88fb47dab1b0000e85745980d86a74551f14709859089cf796f109191`.

Reproduce the native witness in a private copy of the pinned tree
and compiler environment:

```sh
cp /path/to/java/tools/reference/native_bulk_sky_seed_fixture.calx \
  src/test/native_bulk_sky_seed_fixture.calx
/path/to/calx build --release --jobs 2 \
  src/test/native_bulk_sky_seed_fixture.calx -o bulk-sky-seed-proof
./bulk-sky-seed-proof /tmp/native-sky.bin
```

Run `calcite.world.NativeSkyBulkSeedTest --native /tmp/native-sky.bin`
on the compiled Java main/test classpath. Without arguments the test
compares scalar/candidate and checks the pinned native SHA-256.
`--emit /tmp/java-sky.bin` emits the entire compared witness.

The following 12 existing focused Java suites also passed:
GeneratedLightHandoffTest, SavedLightingWorldTest, SkyLightLayerStoreTest,
LightArrivalBatchTest, LightChunkReplacementTest, LightColumnWithdrawalTest,
HorizontalSavedLightTest, SparseSavedLightTest, StockCompactLightImageTest,
WideFullLightingStorageTest, FixedBlockLightTest, PersistentBlockLightTest.
Those retain the existing default owner.

## Isolated measurement

After the correctness suites finished, one ABBAAB comparison used six
fresh JVMs, OpenJDK 21.0.13.1, CPU 8 affinity and fixed 512 MiB heap.
Each fork used 10 warmup / 20 measured pure seed turns and 6 warmup /
8 measured ordinary full turns. Every turn processes three
already-authored nine-column source cohorts.

Reproduce on the compiled main/test classpath with the same fixed heap
and affinity, alternating variants as above:

```sh
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeSkyBulkSeedTest --bench-all scalar 10 20 6 8
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeSkyBulkSeedTest --bench-all native-seed 10 20 6 8
```

The `seed` phase times just direct skylight source seeding of the
already loaded and initialized cohorts. Fresh engine construction,
Anvil setup, FIFO drain, packet encoding and witness verification
are outside that timed section. The `full` phase begins with existing
physical source Anvil files; times their loading, arrival initialization,
all three seed/drain phases, full packet observations, ordinary
projection, physical saving and cold reopen. Creation and copying of
fixture input files are excluded, as is the final whole-image hash.
The per-scene elapsed, thread CPU and allocated bytes are summed.

All 120 seed rows produce the same sky packet SHA-256
`f2a70714981d086d3c75e24bc3e295a4125878f24f23d402700f7a9190ee9343`
and drain 499,596 entries. All 48 full rows reproduce the independently
captured native 3,650,903-byte witness, SHA-256
`67171e340dacae31d6d31d49a01734273d62ade0af00e8dbe622608f6ecea330`,
and drain 764,484 entries. Every measurement is retained in
`evidence/native-bulk-sky-seed-java-ab.tsv` (the seed phase column
is attached to the original unlabelled seed stdout rows).

Median of the three fork medians:

| Phase | Elapsed A -> B | Thread CPU A -> B | Allocated bytes A -> B |
|---|---:|---:|---:|
| Pure direct sky seeding | 4.935 -> 2.933 ms (1.68x) | 4.950 -> 2.948 ms (1.68x) | 11,081,104 -> 10,744,768 (-3.04%) |
| Load / init / seeds / drain / save / cold | 183.830 -> 180.530 ms (-1.80%) | 148.637 -> 144.442 ms (-2.82%) | 218,907,276 -> 216,158,440 (-1.26%) |

Each candidate fork median beats each scalar fork median for the pure
seed elapsed and CPU measurements, but the candidate's third fork
allocates more in that phase (15,514,504 bytes). Full wall pair
medians: 195.403 -> 172.150, 180.346 -> 180.530,
183.830 -> 184.054 ms. Only the first of these three comparisons
is favorable; the other two slightly regress. Full CPU/allocated
medians all improve, but the full elapsed benefit is neither
consistent nor substantial. Therefore the native algorithm remains
an explicit package-local reference and the scalar owner stays the
default. This is a scoped Java-vs-Java measurement, not a native-vs-Java
or whole-server speed claim.
