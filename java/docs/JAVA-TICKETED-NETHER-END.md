# Separately owned Nether and End generation

`SavedWorldStart.stockGeneration` selects the saved dimension's noise generator,
biome source, seed, bounds and skylight. Construct a
`TicketedStockWorld.Spec` with that generation and call
`TicketedStockWorld.openDimension` for the Nether or End. Supply the same stock
structure assets required by the Overworld when structures are enabled.

The returned `Dimension` owns its ticket graph, workers and scheduled work. Its
host reports player entry, movement and departure on the owner thread, calls
`tick`, and can use `chunks()` for a ticket-backed `PlayerChunkView`. Player
entry and movement include the dimension identifier. The prepared cohort service
continues to accept only the Overworld owner.

The existing save lease permits one stock storage owner per opened world.
Concurrent dimensions need a shared global clock and function scheduler, separate
storage leases per dimension, and dimension-aware player admission and transfer.
Those facilities remain outside this route. The existing local clock preflight
requires a pose-only save with an Overworld spawn. The standalone owner does not
write global clock or player state. Its host supplies block and fluid callbacks
and persistence through the existing simulation hooks.
