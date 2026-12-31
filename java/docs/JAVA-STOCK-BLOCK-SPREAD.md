# stock 4x4 structure spread source

The original native `Worker.starts` prepares one candidate mask for
its 4x4 chunk block (`prepare_block_spread`) before running the existing
ordered `create_structures_in_block` for each chunk. A stock random
spread with spacing of at least four can compute only the intersecting
spacing-cell candidates (at most four) instead of repeating the same
seeded candidate generation for each of the sixteen chunks. The
candidate mask is not a structure start, neither does it establish
frequency, exclusion, member, placement or generation readiness.

The Java explicit source owner prepares the same three mask statuses
(normal check, impossible, candidate bits) over the owning placement's
existing eligible list. It uses the existing ordinary world-seeded
`potentialCell`, not a new RNG or saved result. Ensuing frequency and
exclusion checks retain their original order and weighted member/start
construction. Concentric rings and spacing below four stay on the
original path. A dimension-origin candidate has just its existing
origin bit. The block mask is private to its placement and refuses
foreign coordinates. `startsBlock` traverses the original z/x order;
no new live/retained placement, provider, custom structure or save
admission is added.

`StructureStarts.withNativeBlockSpreads` is an explicit source
comparison lane for a fresh stock owner, not a default optimization.
When used for the existing 17x17 reference window, it creates at most
25 private masks, only at the actual start cache miss, and drops all of
them at the end of that window. Existing reference-window X/Z order,
completed overlap, positive/negative result cache and physical retained
views are left intact. Out-of-stock-window candidate preparation stays
on the existing scalar path; ordinary default calls still use scalar.

## actual native source and storage

`java/tools/native_stock_block_spread.calx` runs original native
`Worker.new`, actual ring jobs and `Job.Starts` with the pinned stock
26.4.1 assets and no saved inputs, across normal multi-noise seed 42,
fixed plains seed 20261110, fixed Nether seed 42, and explicit stock
flat plains seed -43. The actual `Job.Starts` output contains 247,458
bytes, SHA-256
`ab86c8bd3aa257fcc89cceb782be012f017b41d222d9d39fcc5a2960cfd794b2`.
It is not a reconstructed placement oracle.

`NativeStockBlockSpreadTest` checks the full ordered native Start NBT
(including all piece compounds) against both scalar and comparison
owners: 23 jobs, 368 columns, 11 starts and 1,045 pieces; actual bastion,
fortress, stronghold, plains village and taiga village families. All
11 positive columns are written to real current STRUCTURE_STARTS MCA
slots, cold-reopened, and native NBT and identical Java physical bytes
compared. A further 2,304 scalar-equivalent placement/reducer/exclusion
and ring-fallback decisions exercise signed and near-world-edge block
coordinates; foreign coordinate guards are tested. Three actual
adjacent reference windows preserve all complete starts and references
with the original scalar reference owner. No active placing of
structures or generic provider/worldgen parity is claimed.

Reproduce the original fixture by compiling the native tool with
pinned d41d6e11 in the native source tree where
`oracle/jars/server-26.4.1.jar` is present. Run the Java test with
`CALCITE_TEST_PLAY_ASSETS` pointing to the same verified stock assets.

## measured comparison, default unchanged

`BenchmarkStockBlockSpread` measures actual three adjacent 17x17
reference windows at fixed stock Nether seed 42 with fresh independent
start owners; timed section excludes owner construction and subsequent
receipt hashing. Three fresh JDK21 JVMs with CPU4 affinity, four warm
rounds then alternating ABBAABBA; all full serialized starts and
reference SHA receipts match
`cd38bfc79d36a443a83ab5e390fbdc25e9f374e2254993e7e6a056a08ae7aef7`.
Raw wall, owner thread CPU and allocated byte observations are in
`java/docs/evidence/native-stock-block-spread-abba.tsv`.

| fork | scalar wall median ms | mask wall median ms | scalar CPU median ms | mask CPU median ms |
| --- | ---: | ---: | ---: | ---: |
| 1 | 13.012 | 15.616 | 5.178 | 6.765 |
| 2 | 9.597 | 12.123 | 5.827 | 6.455 |
| 3 | 17.578 | 29.962 | 4.762 | 10.025 |

Allocation per cohort declined from 1,117,064 to 1,085,160 bytes (2.86%),
but all three fork wall and CPU medians regressed. Consequently the
native source lane remains an explicit correctness/reference owner;
we do not enable it by default or claim a performance win. These are
Java-vs-Java scoped observations, not whole-server Calx throughput.
