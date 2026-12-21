# Generated chunk assembly performance

This measures `TerrainHandoff.assemble`: materializing a pre-generated
384-block-high Overworld column into ordinary sections, biomes and heightmaps.
The terrain and nine quart columns are produced before timing. The result is
unlit; this is not an end-to-end generation, tick or network benchmark.

## What changed

- A section's biome lookup reaches only a six-by-six-by-six grid of quart nodes.
  Sample those node IDs once. If they are identical, keep the uniform palette.
  Otherwise compute jitter once per node, reusing it at every block while
  keeping the same distance formula, strict tie rule and cell traversal order.
- Pack block states directly from the section's range in the terrain array.
  A uniform section needs no index array or map; a mixed section keeps its
  first-seen ordering and packs words without a division per entry.

The new regression test compares 64 complete wire and disk palette encodings
with the scalar sampler, including negative positions, vertical clamping and a
uniform source that differs from the seeded first palette entry. The stock
biome, terrain handoff, wide flat, fresh lighting and feature handoff tests pass
as well, including native assertions for heightmaps, fluid marks and light.

## Reproduce

From the Java directory after a normal build:

```sh
javac -cp target/jdk-build/classes -d target/handoff-bench tools/benchmarks/HandoffBench.java
taskset -c 6 java -XX:-UsePerfData -Xms512m -Xmx512m \
  -cp target/handoff-bench:target/jdk-build/classes HandoffBench stock
```

Use `uniform` or `mixed` instead of `stock` for the synthetic stress cases.
Each process warms up for six rounds, records ten rounds of twelve chunks and
prints microseconds per chunk, followed by the digest of packet section bytes
and the surface heightmap. Run four fresh processes per build and alternate
their order on the same host and logical CPU. Compare identical digests before
comparing times. The reference Java build was `e9d5bc3`; measurements used
OpenJDK 21.0.13.1 on AMD EPYC 9V45 (Linux).

## Measurements

| Scenario | Reference (ms/chunk) | Candidate (ms/chunk) | Speedup |
|---|---:|---:|---:|
| Stock, both changes | 9.31 | 2.04 | 4.56× |
| Stock, biome lookup only | 9.71 | 2.63 | 3.69× |
| Uniform, biome lookup only | 8.97 | 2.38 | 3.77× |
| Mixed, biome lookup only | 13.93 | 7.29 | 1.91× |

Each row is a separate paired experiment, not a comparison between rows.
In a separate stock run, adding the block palette change reduced median
assembly from 3.03 to 2.46 ms on top of the biome change. All corresponding
digests matched. This does not measure a speedup relative to the native
Calcite server.
