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

### Private uniform light and packet owner

Calx `world/flat.calx:FlatWorld.of` stores the normal chunk-data body and
the settled `FlatChunk.light` once for its infinitely repeated ground.
`FlatWorld.chunk_packet` then supplies only the requested position to that
body. The ordinary Java uniform generator now likewise keeps one private,
lazy immutable packet/light snapshot for its own ground. The first real
3×3 light settlement still uses the existing engine and all its masks and
implicit/explicit layer distinctions. Later requests clone mutable terrain,
use the cached wire sections and heightmap body with their actual position,
and save position-specific NBT through the same persistence path. The
live lighting owner receives its existing implicit-empty-layer handoff
receipt, not the cached mutable light engine.

Reuse is authorized only when all nine checked positions carry the exact
same generator-private ground receipt, their block/biome palettes,
heightmaps and occupancy still match the prototype, and the column is
stock skylit and has no generated entities, POI, ticks or structures.
Any edited center, edited neighbor, biome/height change, mixed ground
owner or request without sky runs normal lighting. Packed-word comparison
does not require scanning dense voxels, creating a world-level global cache
or adding a mutation hook to the block edit path.

`UniformFlatLightTest` checks concurrent first requests and subsequent
signed-position requests on three grounds (classic, luminous and void).
Three settlements supply 15 pristine FULL requests, including concurrent
first admissions, with 18 actual guarded engine fallback cases. A/B
comparisons with the original independent decoration/lighting owner
are exact for 194,203 packet bytes, 264,713 FULL NBT bytes and 32,022
storage-only NBT bytes through physical Anvil close/reopen. Live implicit
zero layers match and caller mutations of returned wire arrays cannot
alter the retained body. This is a source-backed cache ownership port and
a byte comparison against the existing ordinary Java engine, not a
standalone native executable comparison, elapsed speedup, or live edited
world lighting cache.
