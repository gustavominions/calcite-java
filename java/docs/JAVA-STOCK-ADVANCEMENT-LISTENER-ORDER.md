# Native stock advancement listener plans

The native `Advancements.made/build_default_listeners` and
`PlayerAdvancements.loaded/in_own_order` in `world/advancements.calx`
(`0a957126`) use separate JavaHashMap bucket orders for **each** trigger.
A cold save with enough completed criteria rebuilds only the triggers whose
capacity changes. An award unregisters its criterion; completing the
advancement unregisters its remaining alternatives across triggers.
`Network.inventory_awarded` collects all matches for one event before
`award_all`, so two matching alternative criteria may both be granted in
that same event, but another trigger/slot event may not grant a now-muted
alternative.

Previously the Java inventory, consumption, recipe and other already supported
stock trigger paths used ZIP insertion order and retained unclaimed alternatives
even after their advancement was complete. The pinned stock compiler now
retains the original resource/criterion insertion sets and derives each native
bucket order. A cold player's bounded item plan uses the rebuilt rank only
where needed; the default per-item plan remains shared. Live mutes do not
shrink or reorder the table. Synthetic catalog insertion behavior remains
separate. No new triggers, advancement condition/context semantics, custom
catalogs, command permissions, plugin reloads or ABI calls are admitted.

The native `stock_listener_order_fixture.calx` reads the pinned server
registries, uses actual `Advancements`, `PlayerAdvancements` and
`inventory_may_hold`. Java's actual ledger matches 33 ordered-list hashes
across fresh, hot and cold phases, including 1966 fresh inventory and 1791
recipe listeners, and the 23/34 survivors whose relative order differs after
cold reload. Three item candidates in each phase also match. All eight
triggers are drawn from the verified stock bundle, not constructed mocks.

The executable Java tests exercise same-event OR siblings, another slot,
cached different-trigger sibling, cold persistence, repeated actual stock
inventory rewards, held biome/structure/equipment reads, fall physics and
saved advancement file behavior. This proves the stated listener owner
slice only; advancement visibility/UI and unsupported conditions are not
made complete.
