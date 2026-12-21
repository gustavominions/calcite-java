# Saved chunk load: owned palette and heightmap buffers

Named NBT tags remain immutable. Their array getters create a private copy.
Saved section loading now hands that copy to the final mutable storage rather
than cloning it through an intermediate DiskData snapshot and again inside
BitStorage, but only when all in-dimension state and biome disk palettes are
local. If any section uses a global palette, the whole column follows the
original load path, including its biome palettes and heightmap validation.
The guard checks only sizes of recognized palette lists and cannot change
invalid input diagnostics; the existing decoder still validates every tag. The public DiskData and BitStorage APIs still defensively copy
caller arrays. Range and length checks, registry and palette validation, and
all error text remain unchanged. Saved heightmaps validate the packed values
directly, without a temporary unpacked array. Invalid heightmaps still fall
back to rebuilding; no light/NBT aliases reach two owners.

## Benchmark and profile

`SavedChunkDecodeBench` starts with eight real named chunk documents: 24
vertical sections, material and biome palettes, literal block/sky light arrays,
and all four stored heightmaps. The main method is the production
`SavedChunkFeed.decodeStock`. In `named` mode the cost of constructing the NBT
tree from binary is included. In `parsed` mode the already decoded immutable
document is the input, as during ticket-owner assembly from a disk worker.
These runs exclude Anvil I/O, compression, and sending. Packet digests for
both fixtures are checked outside timing.

Baseline `ea056f5`, Linux/OpenJDK 21.0.13.1, CPU 3, 256 MiB fixed heap.
Three paired JVM forks in alternating order per fixture and mode. Each fork
measures 96 chunks per round, 24 total rounds (first eight excluded).
A separate baseline JFR allocation profile confirmed duplicate arrays in
LongArrayTag.value, DiskData and BitStorage along the actual decode path.
The profile primarily sampled palette unpacking and counting for CPU; the
essential input-validation and light-layer ownership copies remain.

## Measuring the local-only path

The first experiment enabled ownership for all palette widths. It lowered
allocation across the board but the dense named global stress fixture had
worse elapsed time in that comparison. This patch deliberately opts out entire
columns that use any global palette. The guarded measurements are median-of-fork-medians:

| Fixture / entry point | Allocated bytes/chunk, before → after | Thread CPU µs/chunk | Wall µs/chunk |
| --- | ---: | ---: | ---: |
| Local palettes, parsed | 280,136 → 197,222 | 169.3 → 116.4 | 341.2 → 265.6 |
| Local palettes, named | 691,201 → 608,352 | 197.4 → 148.5 | 429.2 → 302.2 |
| Global palettes (stress), parsed | 1,028,336 → 1,028,453 | 757.7 → 782.1 | 814.8 → 910.3 |
| Global palettes (stress), named | 5,239,504 → 5,239,520 | 1,792.1 → 1,663.8 | 6,274.2 → 5,667.2 |

Global columns kept their original allocation, and named stress did not
regress in the guarded test. Standalone parsed global had noisier/slower
medians despite the retained path, so these tests do not establish a
universal saved-load latency gain. No performance claim for the fallback.

Both parses of the same fixture
matched exact packet SHA-256, across every JVM:

* Local: `ec7691c37ee96a0402d50d86736a55d89fae2f5765db10a1eae27ea2cdd668d5`.
* Global: `df8375592630f55ddaee305efa51d54a58e890f7f9721b9610ac8439268271bf`.

## One JVM with an A/A/B control

The standalone JVMs above produced noisy and slower global parsed medians.
To distinguish code from JVM and host variation, repeat the parsed load in
one Java thread on CPU 3, with two isolated class loaders using the same
baseline and a third loading the candidate. The test cycles all six orders
with shuffled blocks. Repeat in three fresh JVMs for each shape, using
768 MiB heap. Per JVM and classloader: 1,728 warmup calls, followed by a
sample of 1,152 individual loads. Hash every fixture packet outside timing.

The comparison is against the mean of the two baseline percentiles in
each JVM. The three global stress runs produced, in fork order:

| Metric | Candidate (three forks) | Base B vs base A (same forks) |
| --- | --- | --- |
| CPU p50 | −1.05%, −1.22%, −3.30% | +0.19%, +1.45%, −5.82% |
| Wall p50 | −1.06%, −1.32%, −3.39% | +0.16%, +1.35%, −5.92% |
| CPU p95 | +4.71%, −2.01%, −1.80% | +25.38%, −7.29%, −3.89% |
| Wall p95 | +8.17%, −9.06%, −2.19% | +32.79%, −19.28%, −2.92% |

The global path did not show a repeatable loss in this within-JVM control.
Its single unfavorable p95 comparison is much smaller than the base-to-base
spread in that run. The candidate does not claim a performance gain for
global palettes. For parsed local palettes, candidate CPU p50 fell
27.8–28.4%, CPU p95 fell 19.1–26.8%, and p50 allocation fell 29.3–29.8%
in all three JVMs. Output digests are the same as above.

Compile and run the control with the runner installed outside both isolated
classpaths:

```sh
javac --release 21 -cp "$BASE_CLASSES" -d "$BENCH_CLASSES" \
    java/tools/benchmarks/SavedChunkDecodeBench.java java/tools/benchmarks/SavedChunkDecodeSlot.java
javac --release 21 -d "$RUNNER_CLASSES" java/tools/benchmarks/SavedChunkDecodeAab.java
for shape in global local; do
  for fork in 1 2 3; do
    taskset -c 3 java -Xms768m -Xmx768m -cp "$RUNNER_CLASSES" SavedChunkDecodeAab \
      "$BASE_CLASSES" "$CANDIDATE_CLASSES" "$BENCH_CLASSES" "$fork" "$shape"
  done
done
```

To reproduce:
```sh
javac --release 21 -cp "$BASE_CLASSES" -d "$BENCH_CLASSES" java/tools/benchmarks/SavedChunkDecodeBench.java
taskset -c 3 java -Xms256m -Xmx256m -cp "$BENCH_CLASSES:$BASE_CLASSES" calcite.world.SavedChunkDecodeBench parsed local 24
taskset -c 3 java -Xms256m -Xmx256m -cp "$BENCH_CLASSES:$CANDIDATE_CLASSES" calcite.world.SavedChunkDecodeBench parsed local 24
```

The saved fixture and the score against native are separate. Seven targeted
Java tests, including two owners decoded from the same named document,
malformed palette lengths and ordinals, heightmap fallback, and stored save
reopen, passed. The 442 reference cases in chunk, palette, chunk_nbt and
light remained exact.
