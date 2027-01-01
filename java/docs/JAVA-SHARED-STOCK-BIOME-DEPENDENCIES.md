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
