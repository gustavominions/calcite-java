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

These APIs cover fresh terrain and unstructured feature passes. Structure block
placement, entity and POI handoff, saved partial chunks, world blending, live scheduling,
light initialization, post-processing, persistence and admission remain separate.
The new paths have not been replayed against an independent reference in this change.
