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
