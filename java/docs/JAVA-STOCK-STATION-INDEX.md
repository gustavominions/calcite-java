# Stock cooking / brewing lookup

Native source: `world/recipes.calx` (`cooking_of`, `brewing_of`),
`world/furnace.calx` (`cooking_for`, `cached_cooking`), and
`world/brewing.calx` (`brewing_for`, `cached_brewing`, `is_brewable`)
at Calx/Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.
CAL-336 / CAL-337 / CAL-711.

The verified stock recipe load keeps the exact holder sets already parsed by
`StockCraftingRecipes.ingredient`. Rather than recover those sets by testing
synthetic stacks or rescan all 116 cooking / 292 brewing recipes on each
menu tick, the immutable station catalog now uses:

* cooking: first recipe by (heat, item ID), in registry order;
* brewing: existing potion-containing bottle item, exact effective named
  potion, and a dense reagent ordinal (22 stock reagent holders). Allocate
  rows only for the three actual input bottle types; if the recipe data ever
  uses a wildcard input potion or potion-qualified reagent, retain the
  original ordered matching scan instead of widening the indexed semantics;
* bottle/reagent menu admission: the same immutable item holder memberships
  including the existing potion-input tag, without a stream/boxing scan;
* brewing ticks: first matching bottle for the ordinary continuation check,
  all three exactly once on completion. Keep current fuel, timing, recipe
  results, remainders, output order and state transitions.

No saved-key/cache state, new station behavior, arbitrary recipe registration,
custom predicate execution, guest/menu permission or ABI change. Empty and
nonpositive stack counts cannot select a cooking/brewing recipe, matching
the native early count check. The stock recipe table has no overlapping
cooking or brewing keys, independently checked by the exhaustive witness;
native cached hints cannot change the selected stock result.

## Witness

`stock_station_index_fixture.calx` invokes actual native `cooking_for`,
`brewing_for`, and `template_created` on the pinned 26.4.1 server registries.
Compiler `d41d6e119a66`. Native output
`stock-station-index-native-26.4.1.tsv`, SHA-256
`074f83de739c00851fa4d040a990003f26f67a9de55ea55afbebe0e5a2d78a12`.

`StockStationIndexTest` checks 6,752 cooking inputs (all 1,686 items for
each of four heat kinds, empty, negative), 4,716 brewing inputs (four bottle
kinds, all 47 named potions and default contents, all 22 true reagents and
two controls, absent/negative inputs), full ordered result digests including
recipe IDs, output counts/potions and cooking times; 243 and 292 successful
results respectively. It independently compares each result to a registry
order scan, proves unique stock matching keys, compares both menu holder
memberships for all items, and checks effective potion patch/removal,
presentation and out-of-registry controls. Baseline fails native nonpositive
beef count (picked cooked_beef on count -1).

The real Anvil-backed `ManagedBrewRuntimeTest`, `ManagedHeatRuntimeTest`, and
`ManagedCampfireRuntimeTest` pass: brewed three bottle variants and
swiftness, physical furnace/blast/smoker recipe/fuel records and lit states,
four-slot campfire/soul-campfire outputs and spill entities; compound
journal cuts, cold continuation, clocks, and unrelated queues preserved.

## Scoped performance

`StockStationIndexTest --bench`: mix 16 actual brewing stands and eight
furnace/blast-furnace/smoker menus, ordinary matched and failed inputs,
completion and saved-timer/slot mutations, 400 real `StockStationMenu.tick`
calls per menu per batch, reset menus outside measurement. Same JDK21.0.13.1,
CPU6, -Xmx768m, -XX:ActiveProcessorCount=1, fresh JVM A/B/B/A/A/B;
12 warmup batches (115,200 ticks), five measured rounds of eight batches
each (384,000 ticks/fork). Pooled median of 15 rounds per implementation:

| Per actual menu tick | old scan | indexed |
| --- | ---: | ---: |
| elapsed | 4.0116 µs | 0.0513 µs |
| thread CPU | 3.6153 µs | 0.0488 µs |
| allocated bytes | 7,388.102 | 25.568 |

74.1× scoped thread CPU reduction, 99.654% fewer allocated bytes. Process
CPU samples at this short duration are coarse and not a useful speed ratio.
Every round has identical cumulative slot/timer/recipe-result CRC32C
(`f2844d20`, `0b2b8b6e`, `3eaf3019`, `cf3c3707`, `737c575b`).
This is actual stock station menu tick work, not a whole-server or Java vs
Calx benchmark. The verified static tables have bounded memory proportional
to stock item IDs and the real bottle/potion/reagent domain.
