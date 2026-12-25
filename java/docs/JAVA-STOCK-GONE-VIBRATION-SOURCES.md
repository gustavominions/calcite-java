# stock gone snowball vibration sources

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/entities.calx:responsible_sources, remember_gone_source,
remembers_gone, remove`; `server/network.calx` builds its source list even
when the entities list is now empty (CAL-3110).

The existing snowball owner keeps the identity and projectile owner's UUID
on real removal, not on saved-column unload. The level's game time at
the removal is passed from the existing resident turn. The narrow
owner-thread snapshot returns live snowballs followed by recently removed
ones, in removal order, whose owner's UUID is in the supplied current
online-player set. A player who was offline at removal can be discovered
on a later snapshot during the retained period. Only age less than 100
ticks is admitted; same-tick removals never prune one another. This
matches the native gone-source filtering. No entity ID or owner is added
to client packets or save fields; the history is temporary and not
interaction authority.

`StockGoneVibrationSourcesTest` runs the actual stock raycast and entity
owner against 66 saved projectiles and a real later player launch.
It verifies 67 collisions, 65 simultaneous owned removals, exclusion of
an unowned projectile and an absent owner, the empty live-owner case,
age 99 versus 100, later admission/removal order, vetoed hit, unload,
ordinary Anvil flush, and no attribution resurrection on cold reopen.
Existing snowball bubble/damage/frozen-save/farm-packet/body-RNG tests
also pass. This is a source-derived receipt; a fresh native server
session was not run.

The caller supplies the current online UUIDs; this change does not yet
bind the level's player-roster producer or a receiving vibration listener,
process sensor-resonance events, implement a full `EventSource` for other
entity species, or admit arrows (the original #1753 scenario). It is
the real stock snowball-removal prerequisite, not a complete shrieker,
cushion, or mount port.
