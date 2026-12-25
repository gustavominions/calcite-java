# Stock location advancement trigger (CAL-3051)

Source: original Calcite 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
`src/server/network.calx` (`do_tick`, `trigger_simple`,
`fast_location_filter` and the CAL-3051 world reads), and
`src/world/loot.calx` (`location_matches`, `structures_hold`).
Upstream change 3554159633e7c136d7fc6476a1ae01d329a075dd (#1785).

Prepared Play now invokes the existing owner advancement ledger on each
20th player tick. The bounded location predicates handle a single
`entity_properties` condition for this player, with location dimension,
position ranges, direct biome IDs and direct structure IDs (a scalar or
a list). The equipment predicate now also handles the worn feet item through
the existing stock item condition, and stepping-on accepts a block's
direct ID set. Other predicates and detached biome/structure/block tag
references remain unclaimed. The already-loaded block's biome comes from the
existing 26.4.1 per-block biome palette, not the quart palette. The
structure condition checks each relevant reference's saved piece bounds
through `TicketedStockLevel`, not the bounding box of the whole start. The stepping-on condition uses the
player's real on-ground flag and the physics support block, or
`floor(y - 1.0e-5F)` with no remembered support, as native
`stood_on_at` does in `src/world/body.calx`. This is not the .2F
landing/footstep lookup. The final stock powder-snow criterion requires
leather boots in the feet slot of the actual player's inventory.

Only still-listened conditions are evaluated; a fulfilled criteria group
removes its advancement from further location checks. A sweep remembers
the current biome and structure references where first requested by a
criterion, and each relevant structure-piece result. Awarding happens
after collection of matches, preserving the ledger's criterion order,
existing reward settlement and saved advancement timestamps. No query
is made for a completed or unsupported condition.

`LocationAdvancementOwnerTest` checks actual held per-block biome and
structure-piece queries through the level owner and physical Anvil,
including a gap inside whole structure bounds, an unheld referenced
proto-start, query ordering, 20-tick cadence, dimension/coordinate
guards, completed alternative criteria, saved-claim restart and no
owner promotion or disk mutation. With the verified stock server jar it
also exercises all 68 location criteria in their original JSON shape:
62 biome, 5 structure and the powder-snow/equipment criterion all pass.
The actual held-column owner test includes powder snow with boots in
the wrong equipment slot, wrong feet item, airborne movement, a support
block differing from the feet coordinates, no support with a fractional
height where .2F would select another block, an unloaded column, and
save/restart. The stock criterion sweep is a bounded predicate test, not
an official game client session.

Regression tests include `AdvancementListenerPlansTest` (its optional
registry-snapshot integration unavailable), `UnheldStructureSpawnTest`,
`SavedStartGeometryTest`, and `TicketedStockReadinessTest`. The live Play
dispatch is compiled against the existing owner. The particular native
four-entry last-read cache and level-36 read-ticket lifecycle have not
been established by these Java tests, nor is full location predicate or
whole-server parity claimed. No ABI expansion or performance change.
