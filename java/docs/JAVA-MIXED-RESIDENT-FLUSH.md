# Flush-local selection for mixed resident sidecars

Previously, each dirty entity column scanned the entire orb, firework, snowball, mob and
small-fireball resident maps (the item path already grouped its dirty columns). Extend the
grouping to those supported resident types using a flush-local map of references. Scan each
resident map once, retaining only the residents in dirty columns and their existing insertion
order. The owner is exclusive during this operation. No new persistent entity index, cache,
tick-list ordering, movement rule or synchronization protocol is introduced.

Serialization stays deferred until the corresponding column is processed. The order remains
untouched records, items, orbs, rockets, snowballs, mobs and then small fireballs. Each
individual resident serializer still runs in the same position in that order and can throw
before any storage write. All storage comparison, conflict checking and write handling remain
unchanged. A flush with one dirty column retains its original direct scan.

## Verification

- `DirtyEntityRowsTest` verifies no eager serialization, no clean-column serialization,
  insertion order within each selected column, and propagation of an IOException at its
  deferred position.
- Existing tests passed with assertions enabled: DirtyItemSaveOrderTest, ResidentTurnsTest,
  ResidentRotationTest, ResidentItemMergeTest, ResidentItemBodyTimersTest,
  ResidentItemInertiaTest, ResidentItemRestTest, ExperienceOrbTrackingTest and
  PreparedOrdinaryOrbContinuityTest.
- The benchmark uses actual loaded Anvil entity records, not mocked serializers. Supported
  orbs, rockets, snowballs, pigs and fireballs load through the production owner. It interleaves
  resident types in the initial Anvil fixture, then inserts new orbs, rockets and items across
  dirty columns. It checks the final entity-type order, counts before/after reload, every clean
  column digest, and pending-transfer state.
- A direct old/new comparison used two independent application classloaders in one JVM, on
  cloned copies of the same fixture. With 15,360 clean residents, 32 dirty columns and three
  flushes, it reopened every dirty column, then deliberately changed the last sidecar externally
  and checked that the next flush failed before starting a write, left all digests intact,
  and retained pending transfers. The two physical region files and raw/canonical witnesses
  matched byte-for-byte: **4 files, 1,591,040 bytes** (1,327,104 physical MCA bytes plus
  131,968 raw and 131,968 canonical validation bytes).

## Measured sparse dirty workload

Baseline Java `6925c45` (the preceding item save optimization is present). OpenJDK 21 on Linux,
CPU4 affinity, heap 384–768 MiB, no profiler, assertions enabled. 256 clean columns hold
15,360 supported mixed residents. Each dirty column starts with two residents of each type and
one untouched armor stand; new orbs, rockets and items are added through production APIs.
Use `MixedResidentSaveBench init DIRECTORY 256 32` to produce one fixture and clone it for
independent runs. Run `MixedResidentSaveBench run CLONE 256 DIRTY 10`. Measure only the real
`LiveItemEntities.flush` call (including Anvil serialization, comparison, compression and
storage writes); fixture load, drops, digest verification and reopen are untimed.
Use `conflict` as an additional argument for stale-save validation.

Four independent forks per dirty count, ordered A/B/B/A, four warmups and six measured flushes
per fork. Table values are medians of per-fork medians; main-thread CPU and allocation are
from ThreadMXBean.

| Dirty columns | Wall A → B | CPU A → B | Allocated bytes A → B |
|---|---:|---:|---:|
| 1 (unchanged path) | 13.357 → 13.817 ms | 6.105 → 5.429 ms | 689,716 → 634,404 |
| 8 | 53.777 → 21.431 ms | 25.000 → 9.765 ms | 4,049,448 → 2,723,384 |
| 32 | 67.595 → 39.610 ms | 31.416 → 16.821 ms | 12,938,038 → 9,315,608 |

For eight dirty columns: **2.56× CPU throughput, 32.75% less allocation**; for 32 dirty columns:
**1.87× CPU throughput, 28.00% less allocation**. Both candidate forks were faster than
both baseline forks in both mixed multi-dirty workloads. The unchanged single-column wall
measurement overlaps the baseline's variability. All twelve timed forks had equal complete
canonical sidecar witnesses for their workload. These are resident flush results, not
whole-server TPS, general gameplay throughput or a claim about every entity population.
