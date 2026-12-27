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
per-position generator. Java's stock selector now retains one private ground prototype in the
canonical -64/384 skylit Overworld when `!flat.varies`. A request materializes
nine independently mutable columns before normal FULL lighting and
persistence. No feature job or mutable lighting state is shared.
Non-Overworlds, varying settings, block-entity/POI layers and border positions
keep the previous path.

The uniform prototype follows the actual `FlatWorld.layered_lit` insertion
order: Y, X, Z, setting non-air states into an air-seeded palette. Its six
heightmaps are captured at the same generated terrain cut. Each result owns
exact clones of live block/biome palettes including unused slots; using
the ordinary disk packing as a cloning mechanism would compact them and
break the live packet. This closes the previous full-solid section guard:
native `BlockContainer.Sub4.write_wire` retains both air and the solid key
at four wire bits even after the last air cell is replaced. For a section
growing from four to five bits, the native-style live insertion also
preserves resize traversal/order and sends the aligned eight-bit form.
Disk pack still compacts unused keys normally.

`UniformFlatGroundTest` compares six physical FULL/cold cases (classic,
void, luminous gap, clipped layers, full-solid and sixteen distinct solid
layers). The 54 owned columns retain all six heightmaps, original block and
quart storage palettes, post marks, queues and side data. The four existing
packets are still identical (24,943 bytes); two formerly different packets
now match the source-derived air-slot and resize wire bodies (59,648
bytes), in addition to independent layer-by-layer insertion. All six disk
NBT bodies (51,134 bytes) remain byte-identical to the former generator and
cold decode. Sequential and concurrent holder edits cannot affect another
owner or a fresh request. In these cases, 1,350 former terrain dependency
steps and 564 feature passes become 54 independent materializations, with
the per-generator prototype constructed once. This is source-derived wire
evidence, not a complete independent native server run, timing measurement
or native lighting cache.
