# Bounded shared ordinary stock BIOMES receipts

Native Scheduler shares a single node at a world/stage/position and
keeps its resulting Shared biome rows for actual dependent jobs.
Java's ordinary parallel cohorts already admit a fixed detached
closure, but may repeat aligned pure BIOMES calculations. This
explicit comparison owner (`-Dcalcite.referenceSharedStockBiomes=true`,
default false) coalesces only matching outstanding BIOMES receipts
inside one existing LiveDecorationJobs ticket frontier and exact
StockWorldGeneration instance. No additional chunk, mutable body,
ticket, provider/storage read or external authority is requested.
STARTS stays independent: its structure climate and placement
history and subsequent piece/reference changes are not a proven
immutable shared transition.

Each currently admitted canonical fresh cohort registers its own
existing planned aligned blocks (at most 16 concurrent leases and
1024 reserved keys in the frontier). Single-consumer dispatch takes
the previous direct route and retains no receipt. Overlapping
consumers can share one issued producer only when the incoming
climate tree leaf has identical source and identity. Equal-distance
nearest-biome ties retain that leaf; coordinate and seed alone are
not a valid key. An incompatible history calculates locally. A
producer captures an exact private palette copy and outgoing leaf.
Each consumer gets its own exact palette copy and restores the
outgoing semantic leaf, with both source and incoming identity
checked. No mutable palette, STARTS map or local feature state is
lent. A late admission after a sole dispatch does not reuse it.

A waiting consumer returns a future and does not occupy a worker
thread or acquire a mutable decoration claim. Consume or terminal
release removes the lease reference; the last reference removes the
entry. An unissued producer withdrawal awakens current consumers
without a result so the remaining admitted route can proceed.
An issued pure calculation can finish solely for its healthy
remaining consumers; its revoked mutable cohort cannot publish.
Waiting withdrawal completes its own wait immediately. A fault of
the actual shared computation is terminal to its matching consumers,
not a speculative retry. Terminal completion/fault clears the
cohort's local lease and claim. No cross-frontier/seed/source reuse
or persistent chunk-position cache. Replay, retained/saved, fixed,
foreign, noncanonical and unsupported routes keep their old owner.

## Verified results

Parent 8eca067, pinned native source 0a957126 and verified official
26.4.1 bundle. Existing actual native SourceBiomes.block_4x4 fixture
SHA-256 5cdfe14c0e195d6cc4bf7238fc6cb80d376c600492663d39bf4c02efbc8c610e:
18 aligned blocks, 288 chunks, 319,488 exact quart IDs and 192
subsequent points/leaf identities, six native declines, with exact
incoming and outgoing leaf transitions and independent native/scalar
comparisons. Private receipt mutation isolation, incorrect incoming
leaf/other actual generator refusals, issued producer withdrawal,
unissued cancellation, waiting consumer withdrawal and injected
ordinary calculation fault tested; zero leases/entries/refs/in-flight.

Actual normal structured two-worker fixture centers (4,0),(5,0):
25 shared producers, 22 exact receipt reuses, three distinct semantic
leaf fallback cases; zero leases/entries/refs/in-flight after both
FULLs. Existing 1,088 actual generation turns, two FINISH, prior
raw FULL and packet/sidecar equality and physical cold Anvil; native
A semantic FULL and raw packet exact. No new source demands/tickets.

Actual structure-free three-worker fixture: two overlapping FULLs
with prior raw bytes and packets identical, 688 real generation
turns, two FINISH, two exact physical cold records. Third existing
admission withdrawn after its first aligned stage; no publication
and no extra source requests/tickets. 20 shared producers, nine
exact reuses, 11 distinct-leaf fallbacks, 22 direct dispatches; one
withdrawal and zero remaining leases/entries/refs/in-flight. Existing
level-34 isolated cut still reuses 344 stages then one FINISH.

Run assertions-enabled NativeStockBiomeBlockTest,
SharedStockBiomeLifetimeTest, and StockStructuredScheduleWorkersTest
and StockNativeBiomeWorkersTest with the opt-in JVM property and
CALCITE_TEST_PLAY_ASSETS pinned stock bundle. Logs in
evidence/shared-stock-biome-dependencies-proof.txt. No timing,
default promotion, native cross-worker ordering or full mutable
global scheduler parity claim.

## Isolated two-worker cost comparison (5143964)

Same real structured fixture, seed 42, centers `(4,0),(5,0)`, two
actual admitted workers, two native Finish stages and two physical
cold Anvil reads. A disables the comparison property, B enables it.
Each fresh JVM computes both generic raw reference bodies once before
any measured trial. Timing starts at the first actual `advance`, and
ends after both completed physical FULL publications, cold reads and
receipt retirement. Exact raw packet encoding/comparison against the
reference and native witness occurs outside the measured window. The
existing real overlapping stage meter/worker counts remain enabled
in both routes. Process CPU includes both workers and JVM overhead;
allocation is the JDK's cumulative approximate **all Java-thread**
allocated bytes delta, not main-thread allocation or retained RSS.

AMD EPYC 9V74 VM, fixed affinity CPUs 7 and 8, Debian OpenJDK
21.0.13.1+2-1-deb13u1, `-ea -Xms768m -Xmx2048m
-XX:ActiveProcessorCount=2`. Six independent fresh interleaved forks
`ABBAAB`, 2 warm + 3 measured per fork. One isolated run only, no JFR
or flag search. All timings are seconds per **two-column** workload;
allocation uses decimal GB. Pooled p95 is nearest rank over nine
measured trials per lane (thus the maximum); fork-median pairs are
also shown instead of treating a pooled median as a consistent win.

| Metric | A off | B on | B relative |
|---|---:|---:|---:|
| Pooled wall p50 | 4.799144 | 4.781529 | -0.37% |
| Pooled wall p95 | 5.162497 | 5.049346 | -2.19% |
| Pooled process CPU p50 | 9.220 | 8.930 | -3.15% |
| Pooled process CPU p95 | 9.860 | 9.510 | -3.55% |
| Pooled allocation p50 | 2.782957 | 2.743256 | -1.43% |
| Pooled allocation p95 | 2.794242 | 2.743813 | -1.80% |
| Median of fork wall medians | 4.682594 | 4.896400 | +4.57% |
| Median of fork CPU medians | 8.940 | 9.150 | +2.35% |

| Adjacent interleaved pair | Wall A | Wall B | Process CPU A | Process CPU B | B wall | B CPU |
|---|---:|---:|---:|---:|---:|---:|
| 1A/2B | 4.682594 | 4.896400 | 8.940 | 9.150 | +4.57% | +2.35% |
| 4A/3B | 4.555709 | 4.580331 | 8.790 | 8.890 | +0.54% | +1.14% |
| 5A/6B | 5.062098 | 4.975250 | 9.570 | 9.290 | -1.72% | -2.93% |

All 30 warm/measured trials pass the 1,088 real generation stage +
two Finish checks; 60 raw prior FULL/packet/sidecar comparisons and
60 physical cold records exact, native center A semantic FULL and
raw packet exact on each trial. B always uses 25 producers, 22 shared
reuses, three different semantic-leaf fallbacks, three direct cases;
all leases, entries, references and in-flight dependencies zero at
retirement. Java raw FULL NBT bytes for A and B are unchanged versus
the generic reference, and native A packet is byte-exact, while the
native FULL compound tag is semantically equal (the stored raw native
order is different). Every fork retained the same Java raw body and
packet bytes (full SHA-256 in the evidence). No extra source demand or
ticket appears.

Allocation is modestly better in every adjacent pair, but wall and
CPU are favorable in only one of three pairs. **Keep the shared lane
optional/default false.** No robust meaningful elapsed improvement,
whole-server, native cross-worker ordering or Calx-versus-Java timing
claim. The cost of repeating some pure biome work is not yet shown to
exceed the synchronization, palette copies and scheduling variance in
this full workload.

Reproduce with assertions, compiled current production+test classes
and the same hash-verified official stock assets from the original
fixture. `python3 java/tools/bench_shared_stock_biomes.py --classpath
"$CLASSPATH" --assets "$ASSETS" --output "$NEW_RUN" --cpus 7,8
--warm 2 --measured 3`. Raw per-trial and fork measurements, pinned
asset/output SHA-256 and protocol metadata (no local paths):
`evidence/shared-stock-biome-dependencies-performance.json`.
