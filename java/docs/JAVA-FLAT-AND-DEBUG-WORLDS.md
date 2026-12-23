# Flat and debug world generation

`FlatWorldSettings` reads flat settings from a JSON tree or accepts explicit layer
definitions. It keeps the original layers for base-column and spawn-height queries,
and exposes adjusted terrain and the non-motion-blocking layers deferred until
the top-layer modification step. It also resolves structure overrides against a
caller-supplied registry and tag expansion function.

`FreshFlatDecoration.withoutStructures` builds a detached cohort using the existing
feature dependency order. Call `advance` until it returns false, then `take` to
obtain the center 3×3 of unlit columns and pending ticks. The flat decoration
schedule includes the optional lava lakes, eligible biome features, and deferred
layers. The biome's underground and surface structure feature steps are excluded.
The caller supplies the pinned surface and feature facts exports used by the
existing stock feature implementation. A failed pass closes the cohort.

`DebugWorldGeneration` supplies empty base terrain, the barrier and block-state
display, and the entity registry grid lookup. The live stock debug cohort now
places the displayed blocks through the native x-then-z feature-region write
path with flags 2. Its FULL terrain handoff retains ordered pending block-entity
markers, generated POI sections and postprocessing positions. Entity creation,
age-locked babies and their save handoff remain unimplemented: neighborhoods
that could require the negative-coordinate entity display still fail closed.
The debug biome is fixed plains. Only the existing stock pending-entity
materialization subset is supported at runtime; this change does not add every
displayed block's ticker or block-entity codec.

`DebugBlockDisplayTest` runs the saved world generation factory and publishes
three actual debug columns to Anvil, checking the block display, final and
generation heightmaps, marker order, POI sidecar contents and postprocessing.

These entry points are detached generation components. Flat structure placement,
lighting, persistence, live scheduling, and server integration remain separate.
The flat cohort declines generated entity-bearing columns and POI changes using
the same restrictions as the existing unstructured feature cohort. Custom block
and biome registries are outside the pinned registry implementation. Independent
reference replay has not yet been performed for these paths.

`SavedWorldStart.stockGeneration` selects the generator from the saved
`world_gen_settings.dat` data compound. Pass the result to the
`TicketedStockWorld.Spec` constructor that accepts `StockWorldGeneration` to
bind the generator, settings comparison and skylight to the same save. The
existing noise path remains available and uses the supplied stock structure
assets when the save enables structures. Flat generation requires structures to
be disabled or an explicitly empty structure override. Debug requests whose
neighborhood could contain the entity display grid are declined until entity
generation is supported. Inline noise settings and custom dimension types are
outside this factory's supported settings. The ticketed world currently accepts
the Overworld only.
