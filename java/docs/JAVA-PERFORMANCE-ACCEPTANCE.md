# Six-family performance acceptance

This gate measures round trips through the oracle adapters, not dedicated server TPS.
It answers whether the same v1 fixture outputs can be produced faster through
these interfaces. It does not measure connection handling, lighting worker
concurrency, network delivery, user-visible frame time, or render distance.
Keep a future live-load gate separate. The Vanilla goldens are correctness
references, not timings; the optional Vanilla JVM below is actually executed.

## Inputs

- A clean upstream Calcite checkout at `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`
  and its release `src/rig/adapter.calx`. Use the executable and receipt produced
  by `build_native_reference.sh --reference faf2c24c` or by the matching CI job.
  The runner checks the source pin, release receipt and binary hash.
- Build the final Java revision with resources in `target/jdk-build/classes`.
  The runner records the content hash and the operator-supplied commit; provide
  the actual build commit, not whatever happens to be checked out in the harness.
- For Vanilla, use the pinned official 26.4.1 server bundle and a full JDK 25.
  The prep tool verifies the bundle and all extracted dependencies. No game
  account, client or Minecraft Internet service is needed. No Java agent or
  server launcher is run. JDK 25 is required by the upstream Vanilla adapter.
  Run Calcite Java with the same JDK 25 executable for the three-way result;
  measure Java 21 separately if validating its supported deployment default.

```sh
python3 tools/prepare_vanilla_benchmark.py \
  --upstream "$UPSTREAM" --bundle "$BUNDLE" --java-home "$JDK25" \
  --output "$VANILLA_BUILD"
python3 tools/bench_acceptance.py \
  --upstream "$UPSTREAM" --classes target/jdk-build/classes \
  --java "$JDK25/bin/java" --java-build-commit "$(git rev-parse HEAD)" \
  --native "$NATIVE" --native-receipt "$NATIVE_RECEIPT" \
  --vanilla-config "$VANILLA_BUILD/adapter.json" \
  --cpu 3 --warmup 6 --rounds 12 --forks 4 --report target/perf/acceptance.json
```

For Java/Calx only, omit `--vanilla-config`. The Bench reads the sealed corpus
without executing unrelated probes. Its six Linux families are chunk (13),
world/game RNG (182), light (35), chunk NBT (265), scheduled ticks (193) and
palette (129). `--probe NAME` selects a family; `--case PROBE/ID` selects explicit
individual fixtures for smoke/diagnosis only. Use `--verify-only` for a
single untimed proof per side. Results carry accepted fixture IDs, input hash,
literal golden list, measured per-process rounds, peak RSS, JVM versions and
executable/build identity. Exact outputs are checked before and after timing.
If a process fails the checksum, its measurements for that family are omitted.
Both JVMs use the same explicit heap settings, while strict-math flags preserve
the defined Vanilla reference configuration.

## Decision rule

Run on an otherwise quiet machine, with the same logical CPU and comparable
storage and OS, and repeat if results are near the margin. Record steady-state
median cases/s and p95 sweep latency, as well as startup and memory as separate
tradeoffs. A useful engineering claim must survive process restarts and a
second paired run; a ratio barely above 1.0 on one run is inconclusive. Timing
one fixture is not a win for the family. An oracle improvement is not itself
a win on the full Minecraft server. For that claim, separately exercise
equivalent flat and seeded worlds and controls with matched view distance,
chunk output and player/bot load, and report actual TPS, p95/p99 tick time,
chunk latency/throughput and memory. If one server lacks a matched executable
scenario, leave it untimed rather than substitute live-world numbers from
another machine.
