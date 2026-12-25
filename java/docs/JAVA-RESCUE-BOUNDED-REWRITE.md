# Bounded ordinary rescue-journal rewrite frames

Source: upstream #1755 (CAL-2829), merge
`cbe79dcc549d581540cfef85988189018f5e69e8`: ordinary saver journals,
as well as provider journals, gained rewrite batches of at most 8 MiB
unless an individual record is larger. Current upstream
`src/storage/rescue.calx::copy_last` uses frame+batch headers and each
record's header, UTF-8 key and payload bytes to calculate this bound.

The stock Java ordinary owner formerly encoded an entire retained
compaction output into one frame, including an additional encoding solely
to calculate the new file's size. This patch partitions retained records
in their existing Java insertion order into complete format-2 frames
bounded by 8 MiB including the 28-byte frame/batch overhead. An individual
larger record remains whole and is written as its own frame. The actual
existing writer assigns successive sequence numbers, retains the original
aggregate maximum unsigned tick and each record's own tick and payload.
Ordinary append batches (including a player checkpoint) are not split.
Their byte counts are now calculated without unnecessary serialization.
The exact record byte count uses the immutable payload length directly
instead of cloning the payload merely to obtain its length.

The prior #1745 optional-compaction create/refusal gate, physical file
identity, exact extent check, per-frame force, directory fence and
oldest-first retirement are unchanged. All frames in the replacement
must be written before the owner swaps to it or retires any old journal.
A partly written replacement may survive a failure alongside the old
journal; the old writer's original records remain available to ordinary
format-2 recovery.

Validation in JDK 21 on `05356a51` plus the existing #1745/#1751/#1814
overlays: a real stock ordinary journal of eleven 900,000-byte NBT
terrain byte arrays plus a latest overwrite produced one over-limit
multi-record frame before the patch (baseline red). After the patch it
has two complete bounded frames, exact latest record bytes/order/ticks,
exact byte-accounted checkpoint image and the correct sequence for a
subsequent normal append. The normal completed replacement opens through
the real stock owner, restores every record and archives the original
journal bytes. A separate fixture containing the original journal, first
complete rewritten frame and a deliberately cut-off second frame also
recovers all eleven latest records and keeps its two exact source logs.
The fixture tests an interrupted on-disk state, not a real power loss.
The independent frame-boundary check uses a multibyte UTF-8 key, an
exactly 8 MiB frame, a larger singleton, several small records and an
empty rewrite. Twelve existing suites pass: RescueRotationSweepTest,
RescueJournalFramesTest, RescueJournalPlanTest, RescueSaverHistoryTest,
StockRescueReplayTest, NativeRecoveryAttemptTest, DynamicAnvilRescueTest,
RescueCompletedExternalClearTest, RescueLevelReplacementCutTest,
RescueOversizedTerrainTest, RescueOversizedSplitRetirementTest, and the
combined #1745 RescueCompactionRefusalTest.

This is a stock ordinary frame-size/readability improvement, not the
provider chain/flush/retention protocol in #1755, and not the full
offset-based bounded-memory streaming implementation in #1809. The
ordinary rewrite still retains record payloads and reads whole frames
on the input side; it no longer allocates a single giant output frame
or an extra copy just for size accounting. There is no throughput,
memory-RSS, official Windows crash or whole-server parity claim.
