# No-load stock collider lookup slots

The four-slot, FULL, load=false lookup from Calx 0a957126
(`world/chunk_reads.calx:ChunkReads.hit,remember,store`,
`server/level.calx:peek_block_chunk_k,swept_state`) now has a narrow
actual Java owner binding. The ordinary resident collider's individual
cell collector and swept-body collector share one synchronous geometry
scan path. Its lookup slots are newest-miss first, never promote a hit,
and remember both a held column and an absent column. A fifth distinct
lookup evicts the oldest slot. Cell order, dynamic overhang handling,
outside-world reads and the existing missing-column collider policy are
unchanged. A catalog not pinned to stock continues the old scalar path.

The Java holder is read-only, owner-thread confined and **query scoped**.
No actual collider visitor dispatches mutations or advances chunk work
while the holder is open. It retains no live column across scans and
clears references when it closes, even on an exceptional scan. No
loading lookup, UNKNOWN ticket, pending queue, full-tick cache,
status other than FULL, region-owner transfer or new network behavior
is implemented here. The independent held all-air proof remains pure;
it cannot stand in for native Level.read_air's request ledger.

## Validation

`ResidentHeldAirRowsTest` now checks an actual four-owner level against
direct block reads and an independent ordered deque for 4,096 slot
transitions, including negative chunk coordinates, absent columns,
FIFO versus LRU, absent hits, out-of-range cells, foreign-thread hits,
closed scope refusal, and edit/clear then new scan. Its existing 1,920
scalar-vs-stock collision lists and movement results, three additional
four-column proof/neighbor checks, and no extra terrain loads still pass.
The comparison's unpinned stock-identical catalog uses the old scalar
reader, not the new slots.

Existing ResidentDynamicLanding (including live moving fence, piston
progress and shulker lid plus 60 persisted items), ResidentWaterFall,
ResidentCorpseTravel, ResidentItemEscape and ResidentGrowthRoom also pass.
The cache's ordering test is based on the source and an independent Java
model, not a fresh native executable. No speed measurement is claimed.
CAL-3242 requires the full ordered level request cache and publication
cut, and remains only partially ported.
