# Exact stock Overworld dense density grids

The regular stock Overworld's final volume is
`add(min(squeeze(grid(main)), noodle), +0)`. The five grids use 4×8×4
cells. The fast path evaluates the same bulk-corner functions in ordinary
volume mode, holds each corner once in a compact per-volume lattice, and
reuses the two X/Z-interpolated planes while stepping through Y. The
noodle range includes its lower bound and excludes its upper bound;
gap/ridge planes are filled only if the original branch is selected.
Squeeze, signed zero handling, Math.min/max and float operation order
are unchanged. There is no approximate material classification.

The path applies only to the built-in, ordinary Overworld final graph
after checking its nodes, raw stock base generation, 16×16 unit-step
section-aligned volumes, and supported coordinates. A custom adjustment
callback, blending, a different preset, another grid shape, and public
density volumes stay on the old route. Nothing in the handoff, lighting,
protocol or persistence has changed.

## Results

Logical CPU2, JDK 21.0.13.1, fixed 512 MiB kernel/oracle heap and 768 MiB
pipeline heap. Source base for full checked Java and native comparison:
`fbb83c9`. Both variants include the earlier stock biome X/Z optimization
and frame changes.

| Comparisons of like workloads | Before | After |
| --- | ---: | ---: |
| Warm density kernel (owner CPU per chunk, seed 42) | 25.934 ms | 4.135 ms |
| Warm density kernel (owner CPU per chunk, second seed) | 26.313 ms | 5.083 ms |
| Cold complete Java component chain, seed 42 at (0,0) | 14.078 s | 10.778 s |
| Matched terrain adapter sweep, 3 exact reference cases | 256.176 ms | 63.855 ms |

The kernel compares six representative chunks, each split into two
192-high spans, across two forks each in ABBA order; seven warmup sweeps
and nine measured sweeps per fork. Both seeds had identical raw float
output hashes. The cold chain includes generation, decoration, light,
framing, Anvil write and reload, with two cold forks per build in ABBA
order. All forks had the same canonical witness and frame length 9,265:
`a5599ff812ac226f91b3c01a7eeec34d22c04ec72e360ef7bd1cd9d151cf5b8e`.
It is a disposable Java component fixture, not server TPS.

Native release `faf2c24c` took **14.737 ms** on the same adapter sweep;
the faster Java is still 4.33× slower there. The group is
`terrain/overworld-far`, `terrain/overworld-origin` and
`terrain/overworld-repeated` (12 single columns plus eight fills).
The matched request frames have SHA-256
`ab0c3953712723cc8b86fca89594acc1072bbdbcd4b87d45262e9c614e78eac8`.
Process order was candidate/base/native then native/base/candidate, with
12 warmup and 24 measured sweeps per process. Every fork verified the
published goldens, and each sweep carried 63,520 response blob bytes.

The focused test compares 4,997,120 floats by raw binary32 bits plus
base blocks, heights and fluid marks. The release-oracle verification
matched 21 terrain, 18 surface, 26 carvers and 2 feature cases, byte for
byte.

## Reproduce

Build the Java classes with JDK 21, then from `java/`:

```sh
javac --release 21 -cp "$CLASSES" -d target/grid-bench \
  tools/benchmarks/StockOverworldDenseWarm.java \
  tools/benchmarks/StockChunkPipelineBench.java
for mode in grid base base grid; do
  for seed in 42 -246097374730668887; do
    taskset -c "$CPU" java -XX:-UsePerfData -Xms512m -Xmx512m \
      -cp "target/grid-bench:$CLASSES" calcite.world.StockOverworldDenseWarm "$mode" "$seed"
  done
done
taskset -c "$CPU" java -XX:-UsePerfData -Xms768m -Xmx768m \
  -cp "target/grid-bench:$CLASSES" StockChunkPipelineBench \
  noise "$SURFACE" "$CARVERS" "$FEATURES" 1 0 1 "$STRUCTURES" "$BUNDLE"
```

For the cold chain use each build on the same CPU and the verified inputs
from [the chunk chain instructions](JAVA-CHUNK-PIPELINE-BENCH.md).
For the native sweep, select the three sealed terrain IDs above in
`tools/bench_acceptance.py`, pass the release receipt for the native
build, and use `--heap 512m --warmup 12 --rounds 24 --forks 2`.

These timing ratios do not multiply across the three different workloads.
