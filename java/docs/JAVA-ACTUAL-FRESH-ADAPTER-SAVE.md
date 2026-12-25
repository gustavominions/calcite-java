# Strict adapter proof on a real exclusive save

This is a detached integration test, not live scheduler wiring or a
sealed sibling-publication capability. It creates a disposable stock
fixture with seed 42, changes that fixture's metadata to the exact
noise Overworld with structures disabled before opening the lease,
then uses the actual `SavedWorldStart.stockGeneration`, its real
registered stock storage, and the same tick codec. No fake storage
or fake atomic capture is used.

At f4501d5 (tree 533e091cbde56e1ce80c8d2a9ed033da57e00f86) the test
captures three initially absent full-height adjacent lanes in one
actual `Storage.captureFreshReadSets` transaction:

- A = (-33,31), B = (-32,31), and C = (-31,31), with distinct permits
  and game times. All real stamped reads have the same save owner and
  revision, and retain the original permit and position. Physical
  terrain/sidecar bytes are unchanged by capture.
- A independently generated from the original empty neighborhood is
  the ordinary reference. The actual detached anchor-reuse adapter
  emits A's durable READY receipt. Its terrain NBT, saved tick queues,
  and persisted/reloaded packet bytes match that ordinary reference's
  persisted representation exactly. The physical terrain slot matches
  the expected raw NBT.
- B receives strict ORDINARY_REQUERY with no speculative body because
  A's real successful publication invalidates the overlapping read.
  B is still physically absent. The test then starts the ordinary path:
  actual storage load returns absent, actual neighbors(B) contains
  byte-identical newly saved A, and `owner.begin(B, savedNeighbors)`
  generates B with that observation and B's original time. Its ordinary
  publication and reload match the expected saved NBT, packet and ticks.
- C is canceled after A's real READY (after atomic read capture), not
  before capture. It returns WITHDRAWN and leaves no terrain, entity or
  POI slot. The actual save is closed and reopened under a new lease;
  A and B still reload exactly, and all three C slots remain absent.

Both A and B generated zero entity sidecar records and zero POI
sections. The fixture verifies actual absence of these empty sidecars
and of all canceled-lane sidecars, not nonempty sidecar publication.

## Important persisted-packet distinction

At both tested coordinates, the ordinary generator's pre-save packet
bytes differ from the ordinary decode of its own saved document.
`publishIfAbsent` deliberately creates the durable packet with its
`SavedChunkFeed` from the document, rather than returning the raw
pre-save section representation. The reference here is therefore the
ordinary **persisted** packet decoded from the independent ordinary
document. Its bytes and the published/reopened packet bytes match
exactly, without normalization. The independent ordinary terrain NBT
also matches raw bytes. Pre- and post-save tick queues match. This
test does not hide or claim to resolve the pre-save-vs-reload packet
difference, and does not report new general packet parity.

## Reproduce

Compile the full main and test source sets first (the test fixture
`SavedWorldStartTest.setUp` is used for disposable world creation).
Compile `tools/benchmarks/RankPrefixBatchBench.java`,
`tools/benchmarks/DetachedFreshBatchAdapter.java` and
`tools/benchmarks/ActualFreshBatchSaveCheck.java` against those class
directories. Set verified assets:

- `CALCITE_TEST_SURFACE_ASSETS`
- `CALCITE_TEST_CARVER_ASSETS`
- `CALCITE_TEST_FEATURE_FACTS`
- `CALCITE_TEST_STRUCTURE_ASSETS`
- `CALCITE_TEST_VANILLA_BUNDLE`

Run `calcite.world.ActualFreshBatchSaveCheck` with the main, test and
tool classes on its classpath. It passed using OpenJDK 21.0.13.1,
logical CPU 6, -Xms768m -Xmx1200m.

This is evidence that the pure batch and actual strict save-owner
capture/publication can be composed without bypassing stale or
withdrawn lanes. It intentionally publishes only the first adjacent
speculative result; it establishes neither a live batch throughput
gain nor a legal sibling-write exemption.
