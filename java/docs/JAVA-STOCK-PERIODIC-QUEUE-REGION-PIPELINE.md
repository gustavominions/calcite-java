# ordinary periodic queue region pipeline

Native D2679 leaves an earlier region's waiting reads a turn before the
next physical region, rather than holding every read through a long series
of writes. The ordinary periodic registered block/fluid tick-container
producer previously called the existing region inbox one group at a time,
awaiting that write before preparing the next, even when successive
regions were disjoint. The existing light and inhabited producers already
use a bounded ordered capture pipeline.

The same actual periodic stock owner now hands consecutive disjoint
canonical inline FULL queue-bearing region runs to the existing inbox
(up to eight runs, at most sixteen rows per run). This does not widen the
ordinary no-peer/no-rescue registry/tick/POI/entity/physical source gates.
Capture order comes from the registered simulation containers. Each
holder receives a durable acceptance in that same order. A clean refusal
of an earlier queued pass with an already-handed successor cannot retry
out of source order: collect the actual accepted successor, retain the
refused queue, and report failure. Unsupported and nonperiodic paths
retain their ordinary ordered fallback. No metadata crosses a failure.

`OnlinePeriodicQueueRegionPipelineTest` uses the actual periodic
OnlineWorldFactory and registered block/fluid containers across two
separate MCAs. While the actual region inbox is held before publication,
both real existing region captures are queued without waiting. An actual
intermediate saved-region read sees the earlier complete durable FULL
while the next region still has the exact old bytes. The four final and
cold FULL images retain all fields and sixteen scheduled rows. In the
second physical world, a real changed first-region source refuses the
earlier pass, the already-queued second region is accepted, metadata
does not publish, and exact source restoration retries the remaining
dirty generation. Both groups retain exact cold bytes.

The pinned native `tools/reference/stock_periodic_queue_pipeline.calx`
uses real LevelTicks.pack and RegionStorage.write/read, with two physical
region turns. On the actual Java witness (columns 0,1,32,33), both
intermediate region reads and all four cold NBTs are byte-exact:
2,044 total final bytes. Native reference binary SHA-256
`98c497b1a8ea3387043835ddce2b2c535cf3b8e8d09171b252bbf8e0b556bca4`.
This verifies the missing periodic producer/read-turn behavior, not
whole-server nonblocking terrain or a wall-clock/TPS speedup. The current
terrain worker still owns the saved-world monitor across physical I/O,
and the full periodic terrain caller still waits for all accepted rows.
