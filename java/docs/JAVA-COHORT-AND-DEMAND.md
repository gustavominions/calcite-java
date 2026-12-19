# Prepared TCP cohorts and stock chunk demand

`PreparedCohortListener` accepts independent loopback connections. Each connection
uses a direct session verifier and the same `SavedWorldStart` lease. The
explicit `PreparedCohortService.run` entry point drives all admitted players
on one tick thread. It allocates unique entity IDs, keeps writes on a serialized
storage lane, and releases failed transports without publishing their pose.
Duplicate verified UUIDs are refused while their reservation or write is live.

The owner pairs players after their target chunk has been sent, updates their
positions and tab entries, and removes them on departure. Paired, in-range
entity requests are delivered to `AfterTick.interacted` on the owner thread.
`PluginCohortCallbacks` can forward use events to the Java plugin host.
The callback does not yet apply combat damage or other gameplay effects.
This service is an explicit, bounded pose route and is not enabled by the
default server entry point. It does not establish general playable parity.

`TicketedStockChunks` advances work only for the current FULL ticket epoch.
It first asks its storage owner for an existing full column, then runs the
supported stock decoration and lighting stages when absent. The storage
implementation must atomically recheck absence and the permit before publishing
and must never overwrite an existing column. A cancelled or stale result cannot
become visible through `ready`. `FreshStockLighting` also produces the saved
chunk document and tick queues.

The current decoration implementation declines structure placement, block
entities, POI edits and generated entities. The general saved-world service
does not yet supply a stock storage implementation or connect this frontier to
player views. Fresh generation and shared TCP behavior have not been validated
by a full replay or real-client run in this increment.
