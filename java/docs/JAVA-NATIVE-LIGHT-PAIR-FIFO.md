# Native light pair FIFO

The pinned native `PairRingQueue` in `src/world/light.calx` stores
packed nodes and entries in parallel primitive arrays, with a
power-of-two ring. It starts at 512 pairs, doubles when full, copies
only pending pairs in FIFO order even when wrapped, and resets head
and tail when empty. A completely drained queue retains up to 4096
pairs of capacity and drops larger backing arrays. The Java
block and sky engines previously held separate decrease/increase
`ArrayDeque<Work>` queues, allocating a Work for every entry.

The package-local `LightPairQueue` ports this actual native data
structure, including the 12-bit entry layout (four level bits, six
direction bits, two flag bits). Both engines have an explicit
candidate constructor that uses the primitive pair FIFO for all four
queues, with unchanged existing enqueue arguments and decrease-before-
increase drain order. Block emission and sky virtual-air flags keep
their existing meaning, and the existing packed node is not remapped.
The stable stock-table `WorldLighting` owner now selects this FIFO
after the isolated measurement below; nonstock, arbitrary-callback
and standalone constructors retain their scalar Work path. No chunk
holder, layer ownership, notification, light attenuation, storage or
admission behavior changes. Native active spread slot/index binding and Dial
are separate source owners, not implemented or claimed here.

## Exact native and cold proof

Native world revision `0a957126`, verified compiler `ff3db0fa`.
Pinned source SHA-256:

- `src/world/light.calx`:
  `8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196`
- `src/protocol/play.calx`:
  `f68171fa2b6f0a7522d7b92484a6e2f94b3027f956f4a0bc50d332d8d11cb366`

The native fixture embeds the unchanged, private `PairRingQueue`
definition from that exact source to exercise the actual algorithm's
wrap/grow/shrink and reuse independently of engine activity. It emits
every one of 18,529 popped pairs in order with their complete signed
64-bit nodes, entry bits and capacity observations. Java verifies
those pairs against an independent reference deque, and tests
every one of the 4096 legal entry bit combinations. Wrapped growth,
capacity retention (2048), release (greater than 4096) and reuse
(512) are explicit.

The physical native part calls the original unmodified native
`Light.new`, `propagate_light_sources`, `block_set`, `run` and packet
and saved-data owners over two complete 3x3 stock cohorts, sky and
skyless, with 24 sections each, covering four Anvil regions around
chunk (-32,0). There are six potential edit positions on every
column, including Y/X/Z section seams. Four batched transitions
introduce emitting/occluding blocks, replace some with torch/air,
remove them, and add emitters again. The native output includes
previous states, full packet bytes, drained counts and save-only
light masks (implicit empty masks removed only for cold comparison).

Java starts from actual FULL Anvil input files, decodes the existing
stock light feed, applies the same ordinary edits through
`WorldLighting.editBlock`, uses the existing projection owner for
the resulting terrain and light, writes all nine columns per mode
and reopens all 18. Cold terrain states, unedited palettes and marker
are verified. The full packets and old states are compared with
the independent native engine. This is not a new persistence owner.

| Realm | Initialize | Seed | Edit 1 | Edit 2 | Edit 3 | Edit 4 |
|---|---:|---:|---:|---:|---:|---:|
| Sky | 0 | 332270 | 99168 | 149524 | 93199 | 80927 |
| Skyless | 0 | 18342 | 60257 | 144839 | 92299 | 60238 |

Native engine and direct queue witness, Java scalar, Java pair candidate and selected ordinary stock owner
have identical complete output, 3,178,222 bytes,
SHA-256 `1a15dc3e228c81655600b87df16d707edc624f2dd53cbcbc89b5e72d905d73ca`.
The actual native log is at
`evidence/native-light-pair-fifo.txt`, SHA-256
`c469386caecefdafe1a29fa40f332697ce8d5915a80dabbe54ad17f3418794cd`.

Reproduce from a private copy of the pinned native tree:

```sh
cp /path/to/java/tools/reference/native_light_pair_fifo_fixture.calx \
  src/test/native_light_pair_fifo_fixture.calx
/path/to/calx build --release --jobs 2 \
  src/test/native_light_pair_fifo_fixture.calx -o pair-light-proof
./pair-light-proof /tmp/native-pair.bin
```

On the Java compiled main/test classpath,
`calcite.world.NativeLightPairQueueTest --native /tmp/native-pair.bin`
compares the independent exact native bytes. With no arguments the
test compares scalar/candidate against the pinned SHA-256.
The promoted default ran the complete native byte comparison
again with an independent third physical cohort. Thirteen focused
regressions passed after selection: FixedBlockLightTest,
PersistentBlockLightTest, SavedLightingWorldTest, LightArrivalBatchTest,
LightChunkReplacementTest, LightColumnWithdrawalTest,
SkyLightLayerStoreTest, GeneratedLightHandoffTest,
StockCompactLightImageTest, WideFullLightingStorageTest,
SparseSavedLightTest, HorizontalSavedLightTest and NativeSkyBulkSeedTest.

## Isolated measurement

Six fresh JVMs in ABBAAB order, same OpenJDK 21.0.13.1, CPU 8 affinity
and fixed 512 MiB heap; 10 warmup and 15 measured turns per fork.
Every turn starts from the same already prepared physical Anvil
source files. Two rows report the summed time for each phase:
`lighting` covers arrival initialization, all source propagation and
edit/drain operations; `full` additionally covers loading Anvil data,
creating lighting owners, packet images, writing and reopening
ordinary cold data. Initial fixture generation/copy, the independent
queue witness and final hash verification are outside both timed
sections.

```sh
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeLightPairQueueTest --bench scalar 10 15
taskset -c 8 java -ea -Xms512m -Xmx512m -cp <main-and-test-classpath> \
  calcite.world.NativeLightPairQueueTest --bench native-pairs 10 15
```

Every turn byte-compares the exact native witness, 3,178,222 bytes
with SHA-256 `1a15dc3e228c81655600b87df16d707edc624f2dd53cbcbc89b5e72d905d73ca`,
and drains precisely 1,131,063 entries. All 180 phase rows (90 turns)
are retained in `evidence/native-light-pair-fifo-java-ab.tsv`.
Process CPU is from the operating system MXBean, with 10 ms
resolution in this environment; caller-thread CPU and allocation
are separately measured.

Median of the three fork medians:

| Phase | Elapsed A -> B | Thread CPU A -> B | Process CPU A -> B | Allocated bytes A -> B |
|---|---:|---:|---:|---:|
| Lighting/edit/drain | 196.138 -> 188.631 ms (-3.83%) | 175.842 -> 170.601 ms (-2.98%) | 200 -> 190 ms (-5.00%) | 298,377,304 -> 289,176,528 (-3.08%) |
| Full load / lighting / save / cold | 246.476 -> 232.699 ms (-5.59%) | 205.535 -> 201.309 ms (-2.06%) | 250 -> 240 ms (-4.00%) | 357,185,032 -> 348,090,848 (-2.55%) |

Adjacent A/B pairs in actual interleaved order (forks 1/2, 4/3, 5/6):

| Phase | Elapsed A -> B (ms) | Thread CPU A -> B (ms) | Process CPU A -> B (ms) |
|---|---|---|---|
| Lighting | 196.138 -> 188.631; 204.726 -> 190.453; 186.558 -> 180.860 | 175.842 -> 170.601; 182.176 -> 173.272; 164.087 -> 159.201 | 200 -> 190; 200 -> 190; 190 -> 180 |
| Full | 246.476 -> 245.881; 249.232 -> 232.699; 235.430 -> 219.385 | 205.535 -> 201.309; 212.064 -> 203.990; 194.600 -> 189.562 | 250 -> 240; 250 -> 240; 240 -> 220 |

All three adjacent fork pairs improved elapsed, calling-thread CPU,
process CPU and allocation in both phases. Full elapsed distributions
overlap; the first full pair improves only 0.595 ms. Nevertheless,
30 of 45 same-turn paired full wall samples favor the primitive
queue, the other two full pair median gains exceed 16 ms, and the
pooled full median improves 242.588 -> 232.699 ms. This is a
moderate, consistent paired result rather than a large speedup.
The measured stable stock owner alone adopts the primitive queue;
the scalar owner remains available, and direct sky seed selection
is unchanged. This is a scoped Java-vs-Java ordinary light operation
result, not a whole-server or native-vs-Java speed claim.
