# Deeper production fast paths

Baseline: `f5119bd`. These are separate paired benchmarks, not speedups to
multiply together or an overall server performance claim.

| Production path | Baseline | Candidate | Measured gain |
|---|---:|---:|---:|
| Dense Overworld base terrain | 154.74 ms/chunk | 72.07 ms/chunk | 2.15× |
| Chunk section packet serialization, mixed palettes | 131.72 µs/chunk | 22.85 µs/chunk | 5.76× |
| Named binary NBT round trip, 24-section mixed chunk | 4.633 ms | 1.907 ms | 2.43× |
| Named NBT save preparation | 444.13 µs | 272.97 µs | 1.63×; −28.3% allocated bytes |

The dense terrain code reuses horizontally interpolated planes within one
vertical density cell. Section serialization writes into one correctly sized
array, including the aligned packet palette case, instead of recopying section
buffers. The named NBT path reuses decoder scratch, copies numeric arrays in
bulk, and checks freshly encoded data bounds without decoding a second tree.
Network (unnamed root) NBT retains its existing path.

The mixed palette packet witness stayed byte-identical across the paired
measurements. Terrain witnesses contain every generated block, both heights and
fluid marks. The measured save payloads were byte-identical, and modified UTF,
malformed input and NBT budgets have focused checks.

The additional light candidate passed correctness but yielded different speed
results on different paired runs; it is not included. The busy scheduler
candidate helped direct drains but worsened enqueue and adapter p95; it is not
included. Further RNG math hurt the adapter and the production carver trial
measured a small gain with noticeable run-to-run spread; neither is included.

A separate matched 3×3 light-engine smoke case on `f5119bd`, same JDK 25.0.2
for both Java implementations, measured 66.01 ms Java, 65.77 ms Vanilla and
17.02 ms native Calcite for the complete case. All three had identical
whole-workload and unlit-control outputs. This case is separate from the
35-case light oracle and measures full adapter round trips, not server TPS.
See [the workload runner](JAVA-CHUNK-PIPELINE-BENCH.md) and
[terrain methodology](JAVA-DENSE-TERRAIN-PERFORMANCE.md).

The full Java pipeline fixture produced the same normalized block/packet/save
witness `a5599ff8…` on the fixed full-height Overworld center after ignoring
only compound-key ordering. Raw binary witnesses vary with JVM map iteration
order even between baseline launches. Single cold passes had opposing timing
results while other tests ran on the shared host. They establish equivalent
output for the measured center, not a pipeline speedup.
