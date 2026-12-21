# Stock Overworld X/Z climate target reuse

Measured against `b33edc7`; independently applies to `5b59c48`. Two runtime files and one focused test in
`stock-overworld-xz-target.patch`. No new public API, no scheduling change,
no memo of a biome result, and no modification to any End or density-volume
kernel.

The shipped scalar Overworld climate tree has five purely horizontal target
coordinates plus a depth offset that is also independent of Y. The plan
accepts only the known node shape: a Y-axis gradient plus a proved X/Z
operand, and five other proved X/Z targets. For the relevant shifted-noise
nodes, Y scale and Y offset must both be positive zero. Unrecognized
operators, nonstock contexts, blends and volume modes do not qualify.
Only this stock Overworld biome-target route uses the owner-context memo.
Each slot verifies the exact X/Z key and holds five quantized values plus
the *raw* depth offset. The Y gradient is added as a float and depth is
then quantized in the original order. Every biome tree walk still occurs
in the same order with the same previous-leaf tie priority.

## Verification

- `calcite.world.StockXzBiomeTargetTest`: 64,512 exact targets, biome
  decisions and previous-leaf object identities over six seeds. Includes
  negative coordinates, slot eviction, packed coordinate wrap and checks
  that other dimensions and the terrain graph do not use the plan.
- Pinned release `faf2c24c` and published references: 210 biomes, 26
  surface, 2 carvers and 2 features, all response blobs byte-for-byte.
- On the 16-chunk quart-palette benchmark both variants had identical
  values in section/Minecraft storage order for each seed.

## Reproduce and interpret

Build the two modified classes against the baseline into an overlay and
compile `StockXzBiomeBench.java`. On a spare core call
`calcite.world.StockXzBiomeBench SEED` with the overlay present
or absent, using four cold-start JVM processes in ABBA order. Logical CPU2,
JDK 21.0.13.1, fixed 512 MiB heap, one 16-chunk region per sweep, eight
warmups and ten measured sweeps per fork with JDK owner CPU timing.

| Seed | Baseline | X/Z memo | Speedup |
| --- | ---: | ---: | ---: |
| 42 | 32.771 ms | 5.677 ms | 5.77× |
| -246097374730668887 | 33.302 ms | 7.267 ms | 4.58× |

This result measures the production quart-palette phase, **not** all
chunk generation or TPS. Raw observations and witnesses are in
`xz-climate-bench.tsv`. Full seed-42 pipeline evidence is a separate
`xz-climate-pipeline.csv` from the existing `StockChunkPipelineBench`
(noise; one center; 768 MiB heap); it includes decoration, light, framing
and disposable Anvil write/reopen.

Cold JVM pipeline observations, order memo/base/base/memo, generation and
decoration 13.191/17.857/15.134/14.097 seconds. Medians 16.495→13.644 s
(1.209×). Entire component pipeline medians 16.641→13.810 s (1.205×,
17.0% lower elapsed time). The absolute wall times vary between forks; these
two pairs are evidence only for seed 42 at center (0,0), not TPS or another
seed. All frames were 9,265 bytes and shared one normalized packet/Anvil/readback
witness: a5599ff812ac226f91b3c01a7eeec34d22c04ec72e360ef7bd1cd9d151cf5b8e.

From `java/` with the chosen build in `CLASSES` and an idle CPU in `CPU`:

```sh
mkdir -p target/xz-bench
javac --release 21 -cp "$CLASSES" -d target/xz-bench \
  tools/benchmarks/StockXzBiomeBench.java \
  tools/benchmarks/StockChunkPipelineBench.java
taskset -c "$CPU" java -XX:-UsePerfData -Xms512m -Xmx512m \
  -cp "target/xz-bench:$CLASSES" calcite.world.StockXzBiomeBench 42
taskset -c "$CPU" java -XX:-UsePerfData -Xms768m -Xmx768m \
  -cp "target/xz-bench:$CLASSES" StockChunkPipelineBench \
  noise "$SURFACE" "$CARVERS" "$FEATURES" 1 0 1 "$STRUCTURES" "$BUNDLE"
```

Use the verified assets described in
[JAVA-CHUNK-PIPELINE-BENCH.md](JAVA-CHUNK-PIPELINE-BENCH.md). The first command
benchmarks the biome stage; the second includes both generation/decoration
and downstream packet, durable Anvil and reload work. Run against each
build and check the two witness types independently.
