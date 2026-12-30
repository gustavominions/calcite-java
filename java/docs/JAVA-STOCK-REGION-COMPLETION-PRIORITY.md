# Native D2679 region completion priority

Exact source revision:
[ellipog/calcite 9286c6b4bd0f34d5b15af8f1b13e891b38702081](https://github.com/ellipog/calcite/commit/9286c6b4bd0f34d5b15af8f1b13e891b38702081).
Its changed production behavior is the `IoState.asks_due` snapshot after
`flush_batch` in `src/server/chunk_jobs.calx`, subsequent non-encoded-ask
consumption, and the below-64-MiB priority guard before another overdue
region. The native regression sends two requests waiting through the first
region, a third afterward and save completions; the first two must be
answered before the second region, the third after it. Oldest physical
write order and saved content do not change.

Java's existing ordinary stock region inbox uses one FIFO write sequence,
separate requests for reads, exact earlier-region overlap barriers, a
one-second overdue threshold and 64 MiB ready-byte limit. Its D2679 due
watermark was incorrectly captured at dispatch. Capture it under the
queue monitor after real region completion instead. Readers that arrived
while its body/header/force was outstanding receive their due turn;
later readers have a higher sequence and cannot extend it. A ready
write added independently of the read queue does not consume those due
read turns. Other overlap, capacity, physical receipt and shutdown
requirements are unchanged. Existing recorded/replay save-point paths
are not made asynchronous by this change.

Physical regression: three initially overdue current region owners and
one later ready write, two requests enqueued while the first actual
journaled coalesced FILE was written and its original descriptor awaited
force, then one request and ready write submitted while the first due
read was held. Observed body/force order:
`w1, r1, r2, w2, r3, w3, w4`. The unmodified dispatch-time baseline
fails this physical regression before the next read is serviced.
Exact 64 MiB modeled ready-byte accounting with four additional actual
queued region stages preserves pressure priority:
`w1, w2, r1, r2, w3, r3, w4, w5`. The byte pressure is
scheduler accounting, not 64 MiB of physical fixture payload. All 18
physical FULL rows across nine passes, durable ordered journal batches
and cold bodies are exact. Existing physical disjoint/overlap/ticket/
neighborhood/one-second/closed-lease suite also passes with assertions.

Together with the ordinary scheduled producer, async terrain encoding
and all-valid dimension cut, this establishes the actual changed
D2679 ordinary region boundary. It does not claim full native storage
provider, journal/replay or official playable-server parity.
