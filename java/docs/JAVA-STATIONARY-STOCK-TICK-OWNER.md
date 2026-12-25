# Stationary loaded stock tick owner

This is a local owner-component gate, not a server tick-rate or multiplayer benchmark. The measurement calls the **actual `TicketedStockWorld.tick()`** with its real `TicketedStockLevel`, `TicketedStockSimulation`, `LiveSimulationHooks`, exclusive saved-world storage, and `LiveBlockPublications`. No sockets, login, client sessions, stations, resident entity simulation, remote auth or registry snapshot are used. Four synthetic stationary ticket holders stand in for view/simulation demand, not connected players.

## Fixture and exactness

The same test-fixture metadata (`SavedWorldStartTest.setUp`, from the current checkout) starts a disposable world for each process. The harness overwrites the 17×17 Overworld area with FULL, lit, deterministic flat-section terrain including crop scenery and eight floor-mounted stone buttons per column, at Y64. There are 32 input positions in the four ticket-anchor columns. View/simulation distance 2, one saved-load worker and a work budget of one; requested saved columns are admitted in sorted waves, one real Anvil job at a time. Six consecutive suspended/satisfied ticks finish holder promotion and register the queues before starting normal simulation. The generation callback **throws** on any attempted generation and the benchmark verifies no in-flight work or retirement during the measured stationary cycles. The witness includes actual order of the FULL, block-body, entity-list and entity-ticking-column sequences.

The deterministic benchmark sets random tick speed to zero. A separate exploratory random-tick fixture was rejected because even independent runs on the same unchanged build produced different outputs; seeded global randomness alone does not fix asynchronous holder-registration ordering. This is a scope restriction, not a claim of random-tick correctness. We select one of the 32 positions cyclically each owner cycle and invoke the actual button-use implementation after the world's tick; release is implemented by normal scheduled block ticks after 20 ticks. The inputs bypass reach/client-session admission. Real block changes flow through the ordinary live persistence and packet-publication path. A fixed synthetic square audience projects visible packet bodies; it is not a `PlayerChunkView` or socket-delivery test.

Two independent timings per cycle: (1) world.tick wall; (2) whole measured owner cycle including button input, publication and synthetic audience packet projection. Owner CPU and thread allocations refer to (2). Witness hashing, exact holder checks, close and reopening are outside per-cycle timers. Process CPU and GC collector-bean totals also include untimed inter-cycle witness accounting. No sleeps or 20 Hz pacing during measurement.

Every process retains three complete length-delimited binary witnesses: measured audience packet sequences, sorted held chunk packets + canonical NBT, and the reopened save's sorted canonical NBT + reloaded packets. Only NBT compound-key order is canonicalized; packet bytes, arrays and list order are exact. Python requires every complete witness file to compare byte for byte against the first process, as well as matching admission order, tick count, clock, publication and packet counts. A failing comparison yields no performance conclusion. Source/fixture and classpath fingerprints, JVM and filesystem are recorded locally.

## Reproduce

Use the same JDK 21 executable and compiled production classes/resources for each target revision (`OLD`, `NEW`). Build the **same current checkout's** fixture class against the current main classes once, and use it for both.

```sh
# From java/:
mkdir -p "$TEST_CLASSES" "$BENCH_OLD" "$BENCH_NEW"
"$JDK/bin/javac" --release 21 -cp "$NEW" -d "$TEST_CLASSES" \
  src/test/java/calcite/world/SavedWorldStartTest.java
"$JDK/bin/javac" --release 21 -cp "$OLD:$TEST_CLASSES" -d "$BENCH_OLD" \
  tools/benchmarks/StationaryStockTickOwnerBench.java
"$JDK/bin/javac" --release 21 -cp "$NEW:$TEST_CLASSES" -d "$BENCH_NEW" \
  tools/benchmarks/StationaryStockTickOwnerBench.java
python3 tools/benchmarks/run_stationary_stock_tick_owner.py "$RESULTS" \
  --java "$JDK/bin/java" --features "$FEATURES" --cpus "$TWO_IDLE_CPUS" \
  --old-classpath "$BENCH_OLD:$OLD:$TEST_CLASSES" \
  --new-classpath "$BENCH_NEW:$NEW:$TEST_CLASSES" --heap 1536m --warm 128 --ticks 640
```

`FEATURES` is the verified stock features export. `RESULTS` must not exist yet and should be on the intended backing filesystem (not tmpfs when making storage comparisons). The runner also accepts only the new classpath, giving two independent current forks without a speedup claim. The generated worlds and witness files are kept locally for auditing; use `--summary-only` to repeat comparison. Neither a server nor a network service is started.

## Measured A/B/B/A: cd06c130 to 3c6893d

Both revisions use identical fixture semantics. EPYC 9V74 logical CPUs 7,8 fixed, Microsoft OpenJDK 21.0.13.1, fixed 1536 MiB heap, Serial GC, ext4. Four independent JVM forks, 128 warm cycles then 640 timed cycles per fork (2,560 measured cycles total). Each fork had 153 FULL loaded columns, 105 block-ticking columns, 65 entity-ticking columns (not 65 simulated entities), zero attempted generation, 1,280 actual queued publications and 3,840 audience packet bodies, 42,240 packet body bytes. Actual admission order and all three full witness files matched in every fork.

Medians of fork-specific nearest-rank percentiles (milliseconds except allocation):

| metric | old p50 | new p50 | old p95 | new p95 | old p99 | new p99 |
|---|---:|---:|---:|---:|---:|---:|
| world.tick wall | 2.521 | 2.646 | 4.228 | 4.284 | 7.919 | 7.121 |
| owner cycle wall | 4.912 | 5.142 | 8.051 | 8.157 | 12.767 | 11.800 |
| owner CPU | 2.855 | 2.903 | 3.847 | 4.049 | 6.439 | 4.798 |
| owner allocation (MB) | 4.072 | 4.079 | 4.101 | 4.100 | 4.102 | 4.103 |

Six GC collections in every fork; median accumulated collection time 17→23 ms, including untimed in-loop bookkeeping. Median process CPU (also including bookkeeping) 4.115→4.020 s for 640 cycles. Fork maxima were variable, with the second new fork reaching 67.749 ms on the owner-cycle timer. These are not 20 TPS compliance measurements; there is no network, normal client work, whole-world scheduler, entity or random-tick load. The new revision has a slightly worse median and a better sampled tail, **no compelling speedup in this already-loaded stationary slice**. This is a useful fixed baseline for future optimization. Approximately 4 MB allocated per cycle for two button publications in this slice merits a separate JFR allocation/CPU investigation before assuming the cause. In particular, generation speedups alone cannot be translated into a loaded tick improvement.

Evidence hashes: admission `0e9cbc92a567fa171800f7aa4200f07b9d3daaa9ae1c4772aa7a026dd5b563b8`; packet `aedfaad5b74c6d97d6226abf56aa20cd05516eaa0e2d39bb2146ca2cdcf0dff7`; held `c6c53c17edb3110660a93f3720eb098321d5fcda1a74c67a8504adf9619cbaf2`; reopened `5f0be3430ec30e4c85587c22bb8505a67cc1152786646bfd56556b0136e23f7c`. Per-cycle raw timing/allocation/count samples, witness file sizes, JVM/source/build fingerprints and all four process metrics: [stationary-stock-tick-owner-cd06c13-3c6893d.json](../tools/benchmarks/evidence/stationary-stock-tick-owner-cd06c13-3c6893d.json). This compact receipt does not include generated save or full witness bytes; those are retained in the local reproduction directory.
