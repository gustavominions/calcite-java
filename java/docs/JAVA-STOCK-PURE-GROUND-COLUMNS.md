# native pure ground provider columns

The native `worldgen.state_providers.Providers.ground_col_noise`
and `worldgen.features.patch_place_ground` owners now have Java
counterparts. A pure simple, normal-noise or dual-noise provider can
produce a native ordered prefix of up to 32 vertical states. The
ordinary vegetation feature pre-scans the bounded prefix before
sampling, respecting first-column acceptance/refusal and the first
nonreplaceable block. Non-pure providers and depth greater than 32
retain the ordinary scalar path, including its RNG.

`FeatureNoiseColumn` is the native unsmeared Stack's y-column kernel:
exact scale-before-frequency coordinate multiplication; separate
f32 multiplication for the slow dual-noise lattice; one X/Z cell
preparation per layer and Y-cell reuse of gradient coefficients.
Every gradient sum, smoothing, interpolation and accumulation is
binary32 in native order. Its immutable flattening is prepared lazily
from the same actual provider's noise, only when a column is requested.
No world state or placement RNG is stored in the column sampler.

DualNoise keeps the native local-variety determination and zero-pick
bypass, one shared shift lane and mixed grouped-shift lanes; singleton
nonzero shifts retain the scalar slow sample. The output and group
scratch is owned by one feature placement, never a global or shared
thread scratch. No new provider declarations or custom/guest admission
are enabled.

## Source proof

`tools/reference/stock_feature_ground_column.calx` runs actual Calx
source at 0a957126 with the authenticated stock 26.4.1 server bundle.
It directly invokes the real native authored
`minecraft:flower_flower_forest` (Noise) and
`minecraft:flower_meadow` (DualNoise) providers and a stock fixed
state. 144 pure columns span signed positions, f32 precision seams,
large coordinates, direction +/-1 and lengths 1–32. Every native
column state is independently compared with native optional_state.
Java verifies **2,643 state results, 2,643 raw f32 slots**, and the
identical placement RNG tail. The uncompressed fixture SHA-256 is
`4dcb8854dc62faa943ed294eeaf72bd151b79461c003f8f3ba628957c52c9fbc`.
The native compiler was d41d6e119a66983359184bdde464281da7c4debb.

The same actual providers drive 12 explicitly configured native
`vegetation_patch` placements with ordinary stock blocks, on both
floor and ceiling, with mixed nonreplaceable terminals and the depth
33 scalar fallback. They generate 936 changed cells. Java compares
all **884,736** states (12 complete 3×3, height-32 regions), each
feature result and RNG tail, then writes and verifies 12 actual cold
FULL center Anvil images. Stock authored vanilla vegetation patches
currently use simple ground providers; these extra explicit detached
features are not claims of naturally occurring meadow-noise ground.
The existing StockMeadowDualNoiseTest (2,125 authored points, 1,536
actual feature placements and 6 cold FULL), FeatureProviderFallbackTest,
OverworldDecorationTest and ForestDecorationTest also passed unchanged.

To recreate the fixture, copy the named module into the pinned
native checkout's `src/test/stock_feature_ground_column.calx` and
build with `calx build --release src/test/stock_feature_ground_column.calx
-o fixture`. Run from a directory with the authenticated
`oracle/jars/server-26.4.1.jar`, redirect stdout to a file, and gzip
without filename/time (`gzip -n`). The Java test main requires
`CALCITE_TEST_FEATURE_FACTS` and `CALCITE_TEST_SURFACE_ASSETS`.

## Scoped measured result

One warmed JDK21 JVM, CPU7, five alternating pairs of 8,192 pure
provider columns (length 2–32, both official providers); compare
native column path against existing per-position Provider.state,
consume identical complete state hashes and RNG tails. Preparation
is excluded. All five pairs favor the column owner.

| pair | scalar/column wall ms | scalar/column thread CPU ms | allocated bytes |
|---|---:|---:|---:|
| 1 | 32.467 / 25.314 | 16.415 / 13.347 | 3536736 / 200856 |
| 2 | 47.520 / 23.902 | 16.380 / 11.884 | 3536736 / 200856 |
| 3 | 32.449 / 20.327 | 16.520 / 12.223 | 3536736 / 200856 |
| 4 | 28.192 / 25.669 | 16.138 / 12.974 | 3536736 / 200856 |
| 5 | 30.288 / 22.384 | 18.282 / 14.182 | 3536736 / 200856 |

Medians 32.449→23.902ms wall (1.36x), 16.415→12.974ms thread CPU
(1.27x), 94.32% less allocation. Run `StockFeatureGroundColumnTest
bench` to repeat. This is an actual source-level provider column
comparison inside Java, not a whole-server or Java-vs-Calx speed result.
