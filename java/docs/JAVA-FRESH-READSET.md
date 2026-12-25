# Fresh generation read-set capability

This is a strict admission prerequisite, not a live rank-batch integration.
The registered stock Overworld storage adapter can capture an immutable
versioned witness under its existing save-owner monitor and lease. The
read set covers the actual radius-one decoration closure and nearby
legacy/blend inputs in the 16-chunk neighborhood. The center's terrain,
entity and POI slots must be absent. The witness does not trust cached
old-area classification, nor filesystem modification times.

A successful ordinary terrain save/publication advances the region
version. Read sets are bound to the current adapter and original permit;
withdrawn or stale lanes cannot publish through the new capability. The
map is bounded to 128 mutated regions; eviction conservatively invalidates
older witnesses. Same-region and adjacent sibling publications invalidate
a witness even where the exact changed slot may not be relevant. A stale
lane must take an independently validated ordinary path. No permission is
relaxed; the preexisting durable publication and sidecar checks remain.
Other dimensions and unregistered adapters do not expose the capability.
The caller must still prove generation settings, shape, seed, and lane
ownership; a READY receipt is durable storage, not live ticket admission.
No guarantee is made against external writers that ignore session.lock.

The runtime does not call this capability yet. Before live integration,
prove legal same-snapshot cohort admission, cancellation, observed input
order, conflict fallback and owner publication. The conservative strict
version policy intentionally cannot make every overlapping lane commit.
Measure capture overhead and first/tail latency before enabling anything.

Standalone `StockFreshReadSetTest` passed using an actual exclusive
SavedWorldStart lease: unchanged capture, adjacent publication/ordinary
edit invalidation, disjoint receipt, withdrawn lane, legacy/blending
input, center sidecar race, lease retirement/reopen and bounded eviction.
StockFullLoadTest, StockPoiUpdatesTest, TicketedStockWithdrawalTest,
TicketedStockHaloTest and StockAnvilJournalReuseTest also passed with the
capability candidate. No server-throughput result is claimed.

## Ordinary fallback and cached old areas

A real save fixture exposed a stale old-area index: an ordinary current
FULL column outside the terrain closure, but inside the blending read
radius, acquired blending metadata. The strict read-set guard correctly
refused it; the ordinary neighbor read incorrectly omitted it because
the region's previously indexed membership had not changed.

After successful stock creation or replacement, reconcile the written
slot's old-area classification with its cached region membership.
All accepted terrain writes have the current DataVersion, so the
remaining classification is the presence of blending_data. A mismatch
invalidates only that region; unchanged membership leaves the cached
set intact. The stock storage adapter does not support terrain deletion.
An existing-slot publication and withdrawn or failed writes do not
change the index. Existing uncertain-save fencing remains in force.

`StockBlendFallbackTest` checks new/removed blending metadata,
creation, unchanged membership, existing-slot no-op, stale publication
refusal and the exact ordinary fallback document on an exclusive save.
This is a correctness fix, not an extension of live batching.

## Atomic capture of a bounded lane group

The storage adapter now also offers all-or-none capture of an ordered
list of up to 25 distinct positions fitting a 5×5 chunk box, each with
its own original permit. All actual absent/legacy/sidecar observations
and version stamps occur under the existing save-owner monitor. The
scanner reads the exact union of the lane footprints once (at most a
37×37 bounding box and nine Anvil regions, excluding unused corner
slots). Each returned immutable witness still records only its own
up-to-four-region footprint and original permit. Invalid, canceled or
ineligible lanes refuse the whole capture.

`StockAtomicFreshReadSetTest` verifies all 25 lanes at the maximum
nine-region footprint, individual version/permit identity, order and
read-only behavior, strict adjacent sibling invalidation, disjoint
witnesses, withdrawal, legacy/sidecar and shape refusal, exact union
gaps, and concurrent ordinary writes against the real storage monitor.
The normal single-lane path uses the same scanner.

This is atomic capture only: callers still establish stock generator
identity and already-admitted same-tick physical worker slots. A permit
may withdraw immediately after capture, and is always checked again
at publication. No sibling-write exemption, live runtime wiring,
or performance claim is introduced.
