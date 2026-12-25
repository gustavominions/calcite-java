# stock scheduled sculk

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/sources.calx:sculk_tick`, `world/block_updates.calx` and
`worldgen/facts.calx:signal_tables`.

The ticketed scheduled-block owner now lets a saved active sensor (ordinary
or calibrated) lose power, notifies the sensor and the block below, and
schedules its cooldown for ten ticks. Cooldown becomes inactive without
changing unrelated properties. Only a dry sensor makes the stopping
sound and takes one float from the bound random source. Ordinary and
calibrated sensors are signal sources, including the calibrated input
face exception and upward strong power. A non-summoning shrieker with
a saved due tick stops shrieking, retaining its waterlogging and block
entity.

`calcite.runtime.StockScheduledSculkTest` covers 480 block states × six
directions × weak/strong, exact phase publications from physical Anvil,
two dry sounds with bit-exact float pitches, silent wet cooldown, matching
saved queue delays across close and reload, and unchanged block entity
tags. A stale tick, an inactive sensor and an out-of-scope summoning
shrieker are left unchanged. This is source-derived expected behavior
checked on the production Java owner, not a native end-to-end run.

This is a prerequisite for #1753, not its completion. Listener selection,
travel, on-arrival source lookup after projectile removal, cross-dimension
player lookup, warden warnings/responses, and the cushion/mount branches
are not provided by this change.
