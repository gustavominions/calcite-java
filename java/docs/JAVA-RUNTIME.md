# Running the Java development server

Requires a full JDK 21. From the repository root:

```sh
./build.sh test
./build.sh package
java -jar target/jdk-build/calcite-java.jar --host 127.0.0.1 --port 25565 --data ./calcite-data
```

The listener serves a Minecraft 26.4.1 status response (protocol 779) and an echoed ping. **This is not a playable server.** The server disconnects login and transfer clients; it does not perform an offline-mode fallback. By default the service is visible only to the local computer. Port `0` selects a free local port; Ctrl-C lets the tick owner finish its current tick, dispatches the stop callback and flushes plugin state on that owner, then closes the listener. To exercise a bounded run, add `--ticks 30`.

No plugin is loaded automatically. Optional `--trusted-plugin ID=/absolute/path/to/plugin.jar` must be repeated for each trusted ID/file pair. Every manifest ID is checked against its corresponding argument. Do not grant this to untrusted code: Java SPI isolation is not a sandbox. Java tick event fields use a signed little-endian i64 in a detached 8-byte array. The production native/Wasm plugin ABI is not implied by these SPI events.

## Ported runtime and what was verified

- `RegionLayout`: D47/D2272 footprint grouping, retaining the lowest available old ID, inheriting player/ticket IDs and per-dimension ownership. Tested against upstream split/merge vectors and independent all-pairs closure on 40 seeded clouds. Chunk-box coverage is tested against direct point enumeration. A lone region owns its whole dimension; unclaimed chunks in multi-region dimensions belong to actor 0.
- `RegionScheduler`: bounded platform workers execute packet and world phases, separated by single-owner global and barrier phases. World-phase command escalations wait for the next global phase, alongside new packet commands, ordered by unsigned input sequence and actor ID. When an actor retires, its pending commands run under the surviving player or ticket heir, or the global actor if neither survives. Actors take notes in FIFO order with `nextMail()`. Unread notes stay ahead of new deliveries, and notes inherited from retired actors keep their sender IDs. Tests compare replay between one and four workers. `RegionActors` adds isolated typed contents, explicit handoffs, and barrier migrations when owners change, including retiring actors. The barrier extracts from live actors before retired ones, delivers by sender ID, then publishes the new layout after adoption. An independent 1-vs-4-worker replay tests stable sender order and preserving an entity with its passengers. Concrete gameplay contents and lent-state redistribution still require host integration.
- `WholeRegions`: the single-owner CAL-1578 route runs on the paced `TickLoop`. One live state owns every chunk in every dimension while the barrier still publishes split/merged entity claims and sorted player/ticket placement. A packet phase that reports a pause or waits for respawn skips global, world, barrier and finish without taking a frozen step or counting a completed tick. The host decides readiness, runs the pause/respawn I/O, and attaches actual saves in the finish callback. A six-attempt trace of phases, entity IDs, layout and frozen steps matches pinned Calx byte for byte. This route is not wired to a playable CLI.
- `TickRate`, `TickLoop`, `ThreadBudget`, `TickWatchdog`, `ReplayClock`: 20 TPS default, freeze/step/sprint state, monotonic pacing, finite shutdown, CPU/IO budgets, independent lateness report, wall/server-paced replay clocks. The watchdog is a library primitive: it never forcibly halts an embedding JVM. Full restart supervisor, crash-report formatting and world lifetime integration are not implemented.
- `ScheduledBlockTicks`, `ChunkTickTable`, `TicksOracle`: scheduled block/fluid queue component, including chunk arbitration, ties, serialization and pending tick state. **193 of 193** upstream Minecraft 26.4.1 strict-math `ticks` case hashes matched at upstream `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Re-run with `python3 tools/score_oracle.py --upstream /path/to/calcite --classes target/jdk-build/classes --probe ticks`.
- `ChunkTickets` and `TicketsOracle`: loading/simulation tracker listeners, forced chunks, active/inactive tickets, timeout, region footprint anchors and typed saved-ticket data. **274/274** upstream vanilla strict-math `tickets` hashes passed, including 54 malformed-data cases.
- `ServerMainTest` launches the actual CLI in a child JVM, negotiates status and ping with an independently encoded TCP client, checks that login fails closed and the process exits cleanly after the requested tick count.

The network status service and plugin clock are integrated in the entry point. There is no world loaded there, so these region/simulation components are available to code but not exercised as a live world by the CLI. These tests do not establish full server, voxel dynamics, timing, GC or replay parity.

## Java-only region scheduling measurement (not a Calx comparison)

Blocking connections run on Java 21 virtual threads, capped before admission. Region computation uses a fixed number of reusable **platform workers**, so a CPU-bound simulation does not consume unbounded carriers or contend in Loom's common pool with blocked network connections. StampedLock publishes immutable ownership snapshots; no lock spans gameplay callbacks. StructuredTaskScope is a preview feature in JDK 21: the build deliberately does not require preview flags. Worker joins form explicit phase barriers.

Baseline using one future per actor, measured on the cloud development computer on 2026-12-18 (JDK 21; JVM reported 9 CPUs). For each configuration: a fresh JVM, 25 warm-up and 150 measured ticks, 64 regions plus the global actor, one identical 30,000-iteration integer kernel per actor per tick, and a fixed unchanged layout. Median, p95 and p99 include all four scheduler phases. CPU time and GC collection counts are process-wide deltas. This is not an idle server, live players or a block simulation.

| Workers | Median ms | p95 ms | p99 ms | Mean ms | CPU ms | Observed GC collections |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 3.466 | 4.333 | 5.295 | 3.578 | 660 | 0 |
| 2 | 1.790 | 2.306 | 3.544 | 1.859 | 660 | 0 |
| 4 | 0.998 | 1.574 | 4.033 | 1.108 | 640 | 0 |

All three returned checksum `169ae64526bed820`. Four workers lowered the median on this workload, but had a worse p99 than two. Zero collections do not imply zero allocation. The current implementation caps task creation per phase at four stripes per worker and directly runs the phase on the coordinator when configured for one worker. On a later run of that implementation under concurrent machine activity, the same checksum was observed, but p95 ranged from 16.46–18.14 ms across worker counts. These runs were not isolated A/B pairs: they cannot establish the magnitude or direction of the change in latency. No conclusion about Java vs the upstream Calx server follows from this benchmark.

```sh
./build.sh test
for w in 1 2 4; do
  java -cp target/jdk-build/classes:target/jdk-build/test-classes calcite.runtime.RegionBenchmark "$w" 64 150 30000
done
```

For a release performance gate, compare pinned Calx and Java end-to-end with identical worlds, packet logs, worker caps, JVM flags, hardware and warm-up; record tick latency distributions, throughput, RSS, allocation rates, GC pauses and result hashes. Do not compare a status-only Java listener with an upstream playable server.

### Paired regression gate (Java scheduler only)

`tools/bench_region_pairs.py` compares two Java revisions of the same scheduler, not a Java server against a different product. Build both revisions, then append the exact same compiled `RegionBenchmark` test harness to each classpath. On an otherwise idle host:

```sh
python3 tools/bench_region_pairs.py --self-test
python3 tools/bench_region_pairs.py \
  --baseline "${OLD}/classes:${CURRENT}/test-classes" \
  --candidate "${CURRENT}/classes:${CURRENT}/test-classes" \
  --java "$JAVA_HOME/bin/java" --workers 4 --regions 64 --rounds 1000 --work 30000 \
  --pairs 12 --margin 0.10 --report region-comparison.json
```

The runner balances and randomizes paired process order; it checks the harness class hash and refuses comparisons with differing workloads, effective CPU counts or output checksums. It computes paired candidate/baseline ratios for p95 and p99. Nonparametric order-statistic intervals for the median ratio use the sign test, Bonferroni-adjusted for the two endpoints. Exit 0: both upper bounds within the chosen slowdown allowance. Exit 1: at least one lower bound exceeds it. Exit 2: inconclusive or invalid. Serial workloads on a busy host may not have independent samples; repeat under isolation before treating results as evidence. This gate is opt-in and does not turn ordinary correctness CI timings into a performance guarantee.

### Additional state/replay primitives

`RegionCounters` ports deterministic block allocation and disjoint overflow strides for entity IDs, fixed/forked entity seed streams, and barrier-delivered map ID requests (including retired actors' replies). `RigGate` encodes the original rig's ack/expect channels, tick/sync markers and bounded chunk-work gate. These APIs are not automatically enabled for ordinary network clients. `LendingAndGateTest` exercises 1,200 unique allocated IDs, overflow retirement, sender-stable answers, fork behavior, marker and timeout boundaries.

## Configuration-to-play spawn preparation

The runtime now has the following opt-in components. The development listener is still status/ping-only; it does not select this implementation.

- `SavedPlayerPosition` reads an already decoded named-root player save, retaining partial fields and ordering saved-position diagnostics like upstream `storage/players.calx`.
- `PlayerPlacement` runs on the actual world coordinator. It handles saved dimensions and coordinates, deferred world spawn, spectator/adventure spawn, seeded survival candidate order, a radius-3 spawn ticket, FULL chunk and entity-load readiness, and spawn ticket upkeep until configuration acknowledgment. On acknowledgment, it commits once, including a second saved-data read with first-read fallback on error. The level supplies accurate collision/lighting and actual loaded entities instead of an empty-world substitute. It is responsible for taking the effective, border-adjusted world spawn from its world implementation.
- `JoinWirePrefix` builds real initial packets from this placement, live dimension registry information, mode/slot/abilities and authoritative server rules. It respects the original world's active dimension order and the Overworld-specific flat flag even when the joining player is elsewhere; saved death location and portal cooldown use the pinned formats.
- `ConfigSpawnBridge` is a bounded implementation of `LoginConfigurationSession.SpawnPreparation`. The authenticated socket submits requests and waits; only the authoritative tick thread can access the world, saves and entity-ID allocator. Use `tick()` in the configuration phase and `shutdownOnCoordinator()` before closing the world. Readiness precedes configuration finish; the client acknowledgment precedes late authorization recheck and bootstrap assembly. Timeout/disconnect releases the reservation with no visible player. The host may reject the finishing client and must build detached packet data without activating an entity; there is not yet an authoritative Play loop that registers one.

`PlayerPlacementTest`, `JoinWirePrefixTest` and `ConfigSpawnBridgeTest` cover these components, including a real separation between virtual network threads and the platform coordinator. The original `src/test/spawn.calx` (walks, collisions, columns, standing and caves) and `src/test/players.calx` (saved fields and files) both passed at `2246d8100`, built with the pinned Calx 34c6db6258fa and LLVM 23.1.5; Java tests cover corresponding supported behaviors but do not claim all world collisions or filesystem data-fix parity.
