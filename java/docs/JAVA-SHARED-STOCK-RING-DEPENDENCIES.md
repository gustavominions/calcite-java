# Shared indexed stock ring readiness

Explicit ordinary comparison lane `-Dcalcite.referenceSharedStockRings=true`.
Default and BIOMES-only comparison are unchanged. No timing claim.

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`. The native scheduler has shared
`searches/search_keys/search_done/search_waiting` and
`take(Made.Ring)` installs one immutable coordinate and releases
the actual waiting STARTS nodes. The previous Java cold ordinary
partial-ring schedule already implements native index ordering and
exact bounded dependencies, but two ordinary overlapping cohorts
each searched the same ring independently.

Native source SHA-256:

| file | SHA-256 |
| --- | --- |
| `worldgen/scheduler.calx` | `80fa8a0de794f9bc9756af17aada6b451894a3d8d3861214813b71ed7d7e1b26` |
| `worldgen/structures.calx` | `795192195f751abe3138e7d44fa6c55a6048678183c2e6c990dd099e58f3c682` |

The new scoped dependency owner in the existing live decoration
frontier registers only the actual existing canonical partial RING
jobs from each already admitted ordinary stock cohort. Same actual
`StockWorldGeneration` identity, original set (stock strongholds),
index, origin and exact incoming structure-placement resolver leaf
must match; the previous forked random request and seed are already
fixed by that actual generator and original index. A result is only
an immutable `ChunkPos` and its incoming/outgoing leaf transition.
The local `RingStages` still owns admission, range validation,
resolved index and all subsequent STARTS and mutable feature work.
The consumer restores the outgoing semantic leaf before installing
its own result. A different incoming tie history executes its
original local search; no search can be synthesized from its seed
or the coordinate alone.

Only one in-flight producer can own each matching request while
admitted consumers remain. A later admission during that search can
attach to it; a request with no remaining consumer is retired,
including a sole completed producer. No world-position cache or
cross-frontier reuse. Bound 16 actual cohort leases and at most 512
reserved search entries. An already waiting consumer returns its
future to the existing worker executor; it holds no new mutable
decoration pass. The pure producer and immutable receipt installation
still pass through their existing local stage/CPU room cursor.
No new ring, terrain, STARTS, feature or Finish job, no new ticket,
admission, provider, storage read or external authority. Full-ring-list,
unstructured, saved/replay, custom/foreign and unsupported paths
do not enter this comparison owner.

An unissued canceled producer releases its still-admitted waiters
to the same pending job, not new work. A canceled waiting consumer
releases immediately without occupying a worker. An already issued
pure calculation may complete solely for remaining healthy
consumers; original canceled mutable publication remains refused
by the existing permit. Actual failed calculations propagate to
their exact waiters with no speculative retry. Completion, fault and
withdrawal remove references, terminal local claim and lease, using
the existing decoration worker lifecycle. No mutable STARTS result,
piece, chunk, RNG object, resolver or biome table crosses the owner.

## Actual native and physical proof

Base Java `4ad211a` with the exact isolated candidate.

`SharedStockRingLifetimeTest` uses the real pinned stock ring
searches and official stock assets, including native seed 42 index 0
origin (-20,-141), resolved (-25,-141), and native independent index
1 resolved (107,48). Matching consumer restores the exact outgoing
leaf and immutable result. Different leaf, different actual generator,
retired entry and wrong/duplicate receipt controls remain fenced.
Issued/unissued producer and waiting consumer withdrawal, actual
dependency fault, and simultaneous pending consumers are exercised.
Final stats: 5 actual producers, 2 uses, 1 mismatch, 3 withdrawals,
1 fault, 0 leases/entries/references/in-flight. Four explicit invalid
receipt/control refusals. Retired/foreign setups also retire before issue.

`StockStructuredScheduleWorkersTest ring` uses the actual existing
two admitted ordinary workers at (-25,-141),(-24,-141) and the
same verified assets. A first issued CPU stage barrier holds the
producer until both actual ring leases exist; the consumer returns
its wait future instead of duplicating the search. Both complete
818 existing local stage turns (including one search and one
immutable receipt installation), two Finish, only the existing two
source demands/tickets. Exactly one actual shared RING producer
and one consumer reuse, zero mismatched/withdrawn/faulted and no
retained lease, entry, reference or in-flight search.

Both resulting FULL, packet and sidecar bodies match independent
preexisting generic ordinary outputs exactly; both physical cold
Anvil records match. Center A also matches the actual prior native
Calx raw FULL 59,197 bytes SHA-256
`fe827eafd93ab1f8278f8f9272eca4edf6b51f5e42d8c3b9ef01b04f51bea22f`
and exact raw light packet 46,438 bytes SHA-256
`9ef4bc5a4abc39d7553762693911038e8f4a8b15f139593029fb7d86652709c2`.
The pinned prior full native schedule/result witness remains
`native-ring-overlap-trace.txt` and
`native-ring-overlap-starts.bin.gz` (decompressed 217,952 bytes,
SHA-256
`4a6c35f7bd0d6b66505ecc1ebf6edef29ffca9bea4e94ef28f919d81445ce699`).
No native parallel completion order or whole scheduler parity claim.

Run the two assertions-enabled Java tests with
`CALCITE_TEST_PLAY_ASSETS` set to the verified stock bundle,
and `-Dcalcite.referenceSharedStockRings=true` for the physical
worker test (`-Dcalcite.referenceSharedStockBiomes=false`).
Raw captured logs in `evidence/shared-stock-ring-lifetime.txt` and
`evidence/shared-stock-ring-physical.txt`. No timing or default
promotion.
