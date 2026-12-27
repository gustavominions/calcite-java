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

### Uniform stock Overworld dispatch

Calx `src/server/play.calx` (`flat_dimension`, `World.generate_flat`) owns one
adjusted ground for the uniform Overworld; only varying layouts enable the
per-position generator. Java's stock selector now retains one private terrain
prototype in the canonical -64/384 skylit Overworld when `!flat.varies`.
A request materializes nine independently mutable columns before normal FULL
lighting and persistence. No feature job or mutable lighting state is shared.
Non-Overworlds, varying settings, block-entity/POI layers, border positions
and solid single-state full sections keep the previous path. That last guard
matters: a section built layer by layer starts with air in its palette; the
generic filled-terrain handoff collapses a uniform non-air section to a single key.

`UniformFlatGroundTest` runs both production and previous full dependency
owners on four signed positions: classic grass, void air, luminous layers
over an air gap, and layers truncated at the world ceiling. It also replays the
native layered insertion order in an independent chunk. Across 36 columns,
all compared live and noise-biome sections, six heightmaps, pending marks,
ticks and side data agree. Four FULL packets (24,943 bytes) and four FULL NBT
bodies (36,645 bytes) match the previous owner byte for byte, including a real
Anvil close/reopen. A post-generation edit changes neither a neighbor nor the
next request. These cases replace 900 terrain dependency steps plus 376
decoration passes with 36 column materializations. These counts are not a
timing measurement, a native light cache, or a complete native-server proof.
