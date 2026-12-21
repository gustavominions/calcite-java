# Cache exact stock Overworld ore corners by chunk

Stock ore-material upscalers ask for the same seeded corner repeatedly.
The generic corner hash cache still handles custom material rules, other
dimensions, incompatible cells and coordinates outside the stock bounds.
For the verified stock Overworld material rule and exact 4×8×4 interpolator,
a bounded 5×5×17 array covers chunk-boundary corners over [-64, 64].
Each member is computed on demand once per owner/chunk. This caches **bulk
corner values only**, not scalar aligned-point values, interpolated values,
material rule results, biome history, or RNG draws. The original float
arithmetic and predicate order are unchanged.

One focused test checks 327,680 scalar/bulk results bit for bit against the
generic path, including negative coordinates, both world edges and owner reuse.
A counter verifies exactly 425 bulk corner evaluations per complete chunk per
grid. The preexisting test for the generic path continues to cover other
cell steps and wrapped integer coordinates.

## Measurement

Java 21.0.13.1 on one pinned Linux core, fixed 768 MiB heap. StockChunkPipelineBench
noise mode, verified assets, stock seed 42, (0,0), two fresh JVMs per version
in base/candidate/candidate/base order, no application warmup. The benchmark
runs production generation/decorations and lighting, encodes a frame, saves
Anvil and reloads. It does not measure ticks, multi-client capacity, or vanilla.

| Full pipeline | baseline | direct corner cache |
|---|---:|---:|
| Run 1 | 9,973.109 ms | 9,539.938 ms |
| Run 2 | 9,896.162 ms | 9,730.551 ms |
| Median | 9,934.636 ms | 9,635.244 ms |

The canonical packet/NBT witness was
a5599ff812ac226f91b3c01a7eeec34d22c04ec72e360ef7bd1cd9d151cf5b8e
and the framed packet was 9,265 bytes in all four JVMs. The raw witness may vary
with NBT compound ordering; the harness normalizes only that ordering.
This roughly 3% reduction is from one pipeline fixture, not a broad parity
or native-throughput comparison.

Targeted correctness against the native seal at faf2c24c: 156 cases,
3,596,340 response bytes, all exact (48 terrain/aquifer/edge, 53 surface,
53 carvers, 2 decorations).
