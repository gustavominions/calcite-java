# Hot-path measurements

This pass starts from `1e12ad1ea`. It reduces repeated skylight source lookups,
uses packed comparisons for palette validation, avoids several resident snapshot
allocations, and shortens common wire decoding paths. Noise octave storage uses
an array. The changes retain the scalar fallback for wide palette entries.

## Results on this host

Windows, Temurin 25.0.5.1, classes compiled with `--release 21`. The native
release adapter is pinned to `faf2c24c`. Each adapter verified the same sealed
outputs before and after timing. Four fresh processes per implementation,
four warmup sweeps and eight measured sweeps per process were used. Ratios
measure adapter round trips, including transport and JSON processing.

| Workload | Java baseline | Java candidate | Native | Java/native throughput |
|---|---:|---:|---:|---:|
| Terrain, 3 Overworld fixtures | 172.729 ms | 166.363 ms | 38.147 ms | 0.229× |
| Palette, full probe | 77.951 ms | 78.058 ms | 49.462 ms | 0.634× |
| Light, `alone` and `caves` | 54.862 ms | 54.538 ms | 27.120 ms | 0.497× |
| Scheduled ticks, full probe | 172.865 ms | 165.180 ms | 165.511 ms | 1.002× |

The cold production component pipeline for one stock Overworld chunk measured
12.757 s before and 12.449 s after, using two fresh processes per revision in
ABBA order. All four produced the same canonical witness. An earlier run
was effectively tied, so the small difference is inconclusive. It includes generation, decoration, light,
framing and Anvil write/reload, without live clients or server ticks.

The isolated packed validation benchmark measured approximately 228–421 ns
against 3,251–4,521 ns for a scalar scan of 4,096 valid slots across the tested
palette sizes. These figures describe the validation kernel only. The paired
native results above do not establish server-wide parity or a 10× speedup.

## Reproduce the adapter comparison

Build both revisions with resources on their classpaths, then run from `java/`.
Use a clean pinned upstream checkout and its matching native release receipt.

```sh
python tools/bench_hot_paths.py --upstream "$UPSTREAM" \
  --native "$NATIVE" --receipt "$RECEIPT" --classes "$CANDIDATE_CLASSES" \
  --baseline-classes "$BASE_CLASSES" --probe terrain \
  --case terrain/overworld-far --case terrain/overworld-origin \
  --case terrain/overworld-repeated --report target/perf/terrain.json
```

The report records classpath and input hashes, individual rounds, startup times,
and the native receipt. RSS is collected on Linux when available. A live-server
comparison still needs matched clients, world settings, hardware and load.
