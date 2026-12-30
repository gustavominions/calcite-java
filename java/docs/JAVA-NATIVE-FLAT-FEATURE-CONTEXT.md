# Native flat feature generation context

The stock native worker chooses `GenContext.new(0, 384, -63,
setup.min_y, setup.height)` for `FlatLevelSource` (Calx `0a957126`,
`worldgen/generator.calx` and `worldgen/providers.calx`). The source bottom
and depth are clamped independently: `max(0, level_bottom)` and
`min(384, level_height)`. They are not the clipped intersection of two height
intervals. Sea level stays -63, the noise shape's `getGenDepth` stays 384 for
the stock Overworld, and the actual decoration origin/write bounds remain
the level's own. The old Java flat decorator used the raw source bottom and
depth regardless of the level, moving relative-anchor ores and other features.

`tools/native_flat_feature_context.calx` uses the actual native stock registered
`Decoration.of_flat`, `Gen`, `flat_terrain`, `RegionChunk`, `Region.around` and
`decorate` owners. A lower-rank dependency closure from the native nine-color
order supplies every contributing pass to the requested 3x3. Equal-rank regions
are disjoint. Native fixed-biome containers, world-generation positional RNG,
registered features and ordinary flat layers are retained. This exercises real
native decoration rather than a standalone anchor calculation or synthetic
placed-feature definition. It deliberately does not link/run the full scheduler;
that larger helper was not retained after a host memory limit. No structures,
custom registries, providers, or live/guest feature authority are introduced.

The six complete center payloads cover positive and negative origins, 64/96/128
and 384 block levels, genuine registered plains/desert/nether_wastes features,
lakes-only control and default -64/384 control. Vanilla asset bundle 26.4.1.
Native fixture: 975,684 bytes, SHA-256
`ffeabd76bb784f5c9862cfcda9685294ecbc5874017bc0edc8f935acd83d6735`.

- Original actual `FreshFlatDecoration`: 7,294 differing states across the
  first three profiles (3,403 / 1,201 / 2,690 of 81,920); heightmaps agree.
- Corrected actual decorator: 237,568 state words and 6,144 final height
  words, 16 actual fluid ticks, six complete post-processing list shapes,
  zero differences. The native outputs include 3,728 gravel/diamond/quartz/lava
  states, including 214 quartz ore and 16 lava in the nether_wastes case.
- All six real Java `FreshStockLighting.finishStorage` FULL bodies written to
  MCA and cold reopened: physical byte identity and native states/heightmaps/
  ticks/marks agree. Block entity and entity lists are empty in these profiles.

Run `calcite.world.NativeFlatFeatureContextTest` with
`CALCITE_TEST_SURFACE_ASSETS`, `CALCITE_TEST_FEATURE_FACTS`, and
`CALCITE_TEST_VANILLA_BUNDLE` pinned to the stock assets. The gzip resource stores
the raw native records. The optional `rawfile before` mode is a diagnostic for
the old class and requires a discrepancy in the first three profiles. Native
compiler `d41d6e119a66983359184bdde464281da7c4debb` (`--release --cpu x86-64-v3`).
This witness closes the actual stock flat decorator's source-context mismatch;
it is not a whole-server parity, full scheduler, or performance claim.
