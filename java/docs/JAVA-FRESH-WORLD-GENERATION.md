# Fresh terrain and feature cohorts

`FreshWorldTerrain` creates a detached column through noise fill, surface rules and
carving. With `withStructures`, it first resolves starts and references within eight
chunks and applies their beardifier during noise fill. The returned structure NBT
contains the column's own starts and references. The factory requires the complete
stock jigsaw projection from `JigsawPools.openStock`. `withoutStructures` explicitly
disables structure generation. `assemble` creates an unlit `TerrainHandoff.Unlit`
with the nine noise-biome columns needed for block-biome selection.

`FeatureDependencyPlan` computes the transitive dependencies of the requested
decoration radius. Overlapping regions are ordered by Calcite's color rank, including
negative chunk coordinates. Passes of the same rank have disjoint write regions.

`FreshStockDecoration.withoutStructures` builds the terrain required by that plan,
then runs stock feature passes against shared mutable columns and retained quart
biomes. `withStructuresIfAbsent` also checks starts and references and stops if a
required column needs structure placement. Call `advance` to execute one job at a time and `take` once the plan has
finished. The result covers the center 3×3, with unlit bodies, post-processing marks
and pending tick queues. Unsupported feature operations, POI edits and entity-bearing
columns prevent a result. A failed job closes the cohort because it may have already
modified its private columns. The cohort can use substantial memory and is intended
for a single owner.

`FreshStockDecoration.withStructures` additionally places supported jigsaw single
and list elements and End city template blocks before each step's features. Open
`StockStructureTemplates` with the verified official bundle. The result's
`Column.structures()` carries starts and references for the save handoff. Jigsaw
elements support empty lists, block ignore, nonselective block rot and nop
processors, and terrain-matching gravity. Templates with entity data, unsupported
processors, block entities, flowing waterlogging, and End city data markers are
declined. Other structure piece types and feature pool elements remain unsupported.
The template path has no independent reference replay yet.

Buried treasure is placed procedurally. It searches below the ocean floor, fills
open neighboring blocks, reorients the chest, records its loot seed and updates
the saved piece bounds. `Column.blockEntities()` carries resolved block-entity NBT
for the packet and save handoff. Unresolved block entities and generated entities
still prevent the cohort from being taken.

Desert pyramids are placed procedurally, including terrain settling, towers,
underground chambers, chest flags and archaeology. Suspicious sand receives its
brushable loot table and position seed. The roof uses the region random stream.
Seed-protection overrides and independent reference replay remain unsupported.

Jungle temples settle against the first contributing chunk and place their
randomized cobblestone, tripwires, redstone, pistons, levers, dispensers and
chests. The saved piece records its height and trap/chest flags. Dispensers
carry their loot table and seed. Independent reference replay remains pending.

Swamp hut placement includes the spruce building, roof, furnishings, fences
and oak supports. The hut's witch and cat require finalized structure-mob
generation and entity handoff. Placement explicitly fails when an unplaced
occupant would spawn in the current chunk. These huts therefore cannot yet
complete a fresh decorated cohort containing their occupants.

Igloo pieces use their rotated stock templates and settle at the entrance's
world-surface height. The top checks its snow cap, and the basement chest
marker assigns the igloo loot table. Template entities in the current chunk
and block entities other than chests are rejected until their handoff exists.

Shipwrecks settle once against the beach or ocean-floor heightmap, preserve
the height-adjusted flag, skip template air, and assign the map, treasure and
supply chest loot from data markers. Template entities and non-chest block
entities are rejected. Flowing-water logging remains unsupported.

Ocean ruins settle on the ocean floor, apply integrity and capped archaeology
processing to the complete template, and place waterlogged loot chests from
data markers. Suspicious sand and gravel retain their archaeology loot seeds.
Drowned markers and template entities require finalized entity handoff and
currently fail explicitly in the affected chunk. Other template block entities
and flowing-water logging remain unsupported.

Entity and POI handoff, saved partial chunks, world blending, live scheduling,
light initialization, post-processing, persistence and admission remain separate.
The new paths have not been replayed against an independent reference in this change.
