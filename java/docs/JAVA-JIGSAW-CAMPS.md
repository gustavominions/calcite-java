# Detached abandoned camp jigsaw starts

The Java structure-start library can explicitly accept `JigsawPools.openAbandonedCamps(path)`
and pass those pools to the overload of `StructurePlacementOracle.run`. This is a
detached structure-start API, not a live generation or block-placement hook.
The default structure overload remains unchanged. It does not imply a complete
`structures` probe. No archive content is shipped with the port.

The loader verifies the exact outer and nested Minecraft 26.4.1 archive digests
before reading bounded pool and template entries. It extracts 58 weighted pools
(including the empty fallback) and 297 camp template sizes and connector
palettes from the caller's local official archive. It does not extract template
files to disk, start Minecraft, access a player's world or resolve arbitrary
pack paths. Processor execution, generation of the declared feature blocks,
farmland/terrain updates, non-camp starts, aliases, and corner-density constraints
are outside this slice.

The assembly ports the pinned Calcite structure RNG order, weighted fallbacks,
template placement and palette rotation, junction matching, deflated-box space
tests, stable priority order, expansion bounds and serialized NBT against
Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The 18 published
abandoned camp `starts` cases match the exact pinned native output, the
published Mojang hashes and a fresh offline Mojang replay. The separate
`bearded-abandoned_camp_forest` case remains unverified on Java: its wider
reference search encounters another jigsaw structure type before returning.
That is not silently skipped, and is not counted as a match.

Run the authenticated optional integration check using your local official
bundle and previously generated structure and surface inputs:

```sh
CALCITE_TEST_JIGSAW_BUNDLE=/path/to/local/server-26.4.1.jar \
CALCITE_TEST_STRUCTURE_ASSETS=/path/to/local/structure-assets.json.gz \
CALCITE_TEST_SURFACE_ASSETS=/path/to/local/surface-materials.json.gz \
./build.sh test
```

Without these inputs the standard test still checks connector rotation,
can-attach rules and rejection of an unauthenticated bundle, and reports that
the optional hash replay was skipped.
