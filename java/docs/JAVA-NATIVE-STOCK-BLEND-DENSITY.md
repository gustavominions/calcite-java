# native stock ground tables and density blending

Calx `blend_tables_of` classifies all stock states once using the exact
leaves/logs tag union, two mushroom blocks and ordinary collision. Java
previously recomputed a block-name suffix predicate for each sampled
old column block. In the pinned stock 26.4.1 registries it disagreed
on six states: bamboo_block and stripped_bamboo_block each has three
axes, none belongs to the native logs tag, and all are ground. The
native stock ground/surface predicate is now a precomputed exact table.
The test compares both flags for all **37,840 states** against the
pinned native-feature facts export; pure fluids retain the previously
corrected ordinary-collision predicate.

The native weighted density method also uses the precise double order
`average + alpha * (noise-average)`. The previous weighted-sum form is
algebraically equivalent but returns a different f32 at cancellation:
the controlled old stone area at block (4,8,4), input -0.2f, formerly
returned the positive f32 0x23800000, not the native +0.0. The corrected
method retains the native order (including the negative cancellation
case at (8,8,4)); this is an observable density sign, not just a decimal
format difference.

Native old_chunk_of additionally ignores biome payloads in an old
section that has no block container; this blender now uses that exact
section filter. The existing ordinary biome-only proto read remains
unchanged. No new saved source or runtime authority is admitted.

`StockBlendDensityTest` compares 4,250 individual native f32 samples,
from the extracted Calx 0a957126 `calculate`, `densities_about`, and
the native `density` method over the controlled isolated edge,
including real stone and bamboo columns loaded from cold MCA. The
biome-only physical old-section control remains ordinary plains for
the blender. The actual ordinary stock blended carver generates 5,505
changes against its unblended terrain, with all 98,304 resulting
TERRAIN states identical on cold reopen. The native reference compiles
the scalar edge method over controlled saved column inputs, not a
second entire server.

Reproduce with
`java/tools/reference/reproduce-stock-blend-density.sh <calx-checkout> <compiler> | gzip -n -9`.
No performance claim is made for this parity correction.
