# Ticketed cohort

`PreparedCohortService.runWithTicketedWorld` binds verified peers to a shared
Overworld ticket level. `TicketedStockWorld` owns the worker pool and scheduled
simulation. The owner settles tickets before simulation and peer turns, then
closes peers before releasing the level and waiting for storage workers.

The caller supplies matching generator settings, a generation factory, tick
registry names and simulation hooks. The storage adapter rejects changed
settings and existing or ambiguous slots. The standard cohort entry remains
available for saved-only sessions.

The current join and movement collision preparation still uses the saved
cohort. This route does not yet provide a mutable shared block/entity world,
complete gameplay hooks or generation in other dimensions. The local clock
preview rejects unsupported saved schedules and realm clock overrides. No
end-to-end replay has been run for this increment.

`PluginCohortCallbacks` advances the Java SPI host before each turn and emits
join and quit notifications as the active player set changes, including on
shutdown. Entity interaction cancellation only suppresses the downstream
callback. Full native and Wasm event routing remains incomplete.

`FreshStockLighting.project` follows the built-in block entity update field
selection, including empty tags for ordinary containers. It does not yet run
the item, text and component wire filters or infer active trial spawner state.
The caller can supply the latter explicitly.
