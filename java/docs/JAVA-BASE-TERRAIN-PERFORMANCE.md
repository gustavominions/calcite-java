# Base terrain generation: stock interpolation corners

Stock base terrain repeatedly evaluates the same coarse density corners from
many adjacent block samples. Cache each corner by density node and exact
coordinates for one stock sampling volume. The cache is bounded and owned by
the sampling context. Hash collisions only replace entries; the full key must
match to reuse a value. Legacy blending and small requests are left on the
existing path. The interpolation expressions and material selection are unchanged.

## Benchmark

Generate two full-height Overworld chunks at seed 42, (-9, 6) and (0, 0),
including base block choice, heightmaps and aquifer fluid marks. Three fresh
JVMs per variant, alternating order on the same logical CPU, two warmup rounds
and three recorded rounds of two chunks per process. OpenJDK 21.0.13.1,
Linux x86-64 on AMD EPYC 9V45. Baseline Java: `fc68bbd`.

The pre-surface Java benchmark went from **2,257 ms to 88.2 ms per chunk
(25.6×)**. Both variants produced the same SHA-256 for generated blocks,
surface/ocean-floor heights and fluid marks. This does not measure decoration,
lighting, packet sending or server tick time.

The optimized Java is still behind the pinned native Calcite `faf2c24c`:
on a separate matched adapter sweep of `overworld-origin`,
`overworld-far` and `aquifers-0`, 338.24 ms versus 11.32 ms median for the three
cases (about 30× behind). Three fresh processes per side, three warmup and five
recorded rounds. That comparison includes probe framing and additional column
operations, so it is not a multiplier to apply to the per-chunk benchmark.

Validation: 83 terrain, 210 biome and 1,001 noise oracle cases matched their
expected hashes. The focused cache test checked 11,416 raw float outputs,
including unchanged legacy-blending callback behavior. Terrain handoff, fresh
lighting and generated feature handoff tests passed.

From `java/`, after `./build.sh build`:

```sh
javac -cp target/jdk-build/classes -d target/terrain-bench tools/benchmarks/TerrainBench.java
taskset -c 2 java -XX:-UsePerfData -Xms512m -Xmx512m \
  -cp target/terrain-bench:target/jdk-build/classes TerrainBench overworld 2 3 2
```

Output is microseconds per chunk followed by the generated data hash.
