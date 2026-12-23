# Named NBT capacity hints

A java-port JFR recording of 240 complete stock Anvil saves after the journal
frame-reuse change attributed about 71.7 MB of weighted allocation samples
to geometric copying in the named-root byte stream and about 33.4 MB to
its final detached copy. Filesystem forces dominated sampled wall time
and remain untouched. The older performance branch already uses bulk
named numeric array writes, but grows the backing stream as well.

Keep one previous encoded-size integer in each immutable chunk document
and pass it to the existing stream when encoding a related document.
No chunk bytes, global cache, or thread-local large buffer are retained.
The initial estimate (including modest slack) is capped at 64 KiB. Normal
stream growth handles bigger or unexpectedly grown roots. Existing bulk
array encoding, network output, and all round-trip/ownership checks remain
unchanged.

The valid named-root test compares all tag kinds, raw float bits, modified
UTF, nested ordered fields and large arrays with an independent contiguous
writer. It also checks loaded documents that shrink and grow, and ownership
of the returned arrays. Actual chunk publication, updates, journal records,
and cold recovery use StockAnvilJournalReuseTest.

## Actual save A/B on perf-hot-paths e0d639947

Use the runner in ../anvil_journal_reuse with baseline and candidate
against the same branch-specific journal frame-reuse classes and fixtures.
Both retain every save/journal validation and durability fence.

JDK 21, CPU 4, workspace disk, 48 warm-up and 120 measured complete saves
per process, five alternating runs each. Frozen named NBT: 34,611 bytes,
SHA-256 b8f03d603f30617cada4b102b7fe3aa88516ebe32d7bc583f51de8b0a83e484c.
All ten measured aggregate frame digests:
7aeeead873fdb61f5b13c670cfbc47c5dfb3919bb8dcd4a37812ba55fd07d5f4.

| Metric for 120 saves | Baseline median | Hint median |
| --- | ---: | ---: |
| Owner allocated bytes | 139,120,888 | 116,152,456 |
| Owner CPU time | 348.287 ms | 302.348 ms |
| Elapsed time | 954.618 ms | 951.649 ms |

Allocation decreased 16.51%, with nonoverlapping sample ranges
(138,898,432–139,497,920 vs 115,907,520–116,298,264 bytes).
CPU median decreased 13.19%, but sample ranges overlap; elapsed median
changed only 0.31%. This does not establish a server wall-clock speedup.
