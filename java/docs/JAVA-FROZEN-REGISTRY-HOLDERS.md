# final selected registry holder freeze

Native #1746 CAL-2676 registry/load.calx, freeze and take_refs, at
0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0; registry/tags.calx builds
required/optional dependencies before freeze. Seeing a JSON tag declaration
is not proof it became a tag. Native refuses a synchronized registry holder
of an entry or tag that did not actually bind.

The actual ordinary SavedWorldStart.registry path retains the deferred
holder facts of both the selected synchronized registry codecs and the
dimension types decoded at startup. Formerly dimension type references were
discarded entirely, and other tag references were accepted from raw
declarations. The same immutable selected pack owner now binds the existing
registry entries and tags exactly as before, then checks the retained
reference names against that final numeric entry/tag table before any
snapshot is returned. A valid empty tag is allowed; a missing, filtered,
or unbuilt tag is not. Built-in block tag failures keep the native
Missing tag diagnostic. Dimension definitions from another captured pack
snapshot cannot be paired with this load even when their names are equal.
Detached codec-only load is not a publishable registry.

The native fixture opens the real official pinned vanilla bundle and eleven
sets of authored selected local files through Pack.folder and load_registries.
Three cases (nested required, optional missing dependency, and valid empty
tag) load; eight refuse: missing required tag dependency, self-dependent tag,
absent tag, absent timeline value, absent default clock, invalid block tag,
filtered stock tag, and a selected cat variant referring to an unbuilt
biome tag. Native source log reasons and dimension network NBT are captured
in the reproducible TSV. The old Java production owner demonstrably returned
a registry for missing_tag while native refused.

The new Java owner loads the same files from an actual initialized local
world: all three positive cases twice cold, 3,824 exact native NBT bytes
across full/compact paths and unchanged final tag member order (including
empty). Eight native refusal reasons match, including after retry; each
repair restores identical known-good full, compact, and final tag bytes
on a fresh cold open. Pack file contents and world-generation settings
remain unchanged. A foreign dimension/pack capture refuses as well.
StockVisualDimensionTimelineTest, StockBiomePassiveCodecTest,
StockAppearanceRegistryTest and StockOrnamentRegistryProjectionTest pass.

No new registry IDs/accepted codec families, guest credentials, plugin
loading, wire admission or gameplay authority. The preexisting flattened
stock tag table and absent worldgen registries (such as carvers, placed
features and structures) are not represented as complete native source
registry ownership. No general native registry freeze or playability claim.
