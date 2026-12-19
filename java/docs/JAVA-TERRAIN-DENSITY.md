# Built-in terrain density and preliminary surface

`TerrainDensity` ports two fields of the vanilla 26.4.1 built-in noise
routers: `final_density` and `chunk_surface_level`. It supports Overworld,
Amplified, Large Biomes, Nether, End, Caves and Floating Islands settings
and a caller-owned sampling context. The public point path uses scalar
sampling; the bounded bulk path returns X/Z/Y order with Y contiguous.
Matching point and bulk positions don't necessarily have identical bits:
the original bulk interpolator advances by steps on its innermost
linear axis, whereas scalar interpolation uses weighted sums. The
preliminary surface is a two-dimensional, pre-material field, not the
height of the finished terrain.

The compiled DAG derives from the SHA-verified Mojang 26.4.1 base pack.
It uses the fresh-world blend (no older chunks and no structure density
modifier). It does **not** place blocks, run aquifers, choose surface
materials, generate structures or features, or schedule chunks. It
does not implement arbitrary data-pack functions, the entire `density`
probe, or alter the default listener. It adds no completed sealed
oracle cases.

## Verify

The dedicated verifier compares raw IEEE-754 bytes produced independently
by the receipt-verified pinned native rig (source
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`), the pinned vanilla adapter
using the original Mojang server classes, and the Java implementation.
The 21 combinations of seven settings and three seeds cover 257 scalar
points and 16 dense, aligned, fallback or mixed-stride volumes per
field, including negative and near-world-border coordinates. The
standalone Java test uses a compact subset of this independent fixture.

From `java/`:

```sh
python3 tools/extract-climate-router.py --terrain VANILLA_SERVER_BUNDLE \
  src/main/resources/calcite/world/terrain-density-26.4.1.json.gz
./build.sh test
python3 tools/reference/verify-terrain-density.py \
  --upstream PINNED_UPSTREAM --native CALX_RIG --receipt CALX_RIG_RECEIPT \
  --vanilla VANILLA_RIG_WRAPPER --classes target/jdk-build/classes \
  --scratch SCRATCH_DIR --report TERRAIN_REPORT.json
```

Use an absolute command wrapper for the vanilla adapter, starting its
original `calcite.rig.vanilla.Main` as documented in
`oracle/vanilla-adapter/README.md` in the pinned upstream. The bundle
SHA-1 is `20079a472e74225dc17f924ae69eb7710b372f58`; the raw Minecraft
JAR or reference output is not included.

The verified run had 5,397 point samples and 65,898 bulk samples
per field, 142,590 total. The concatenated reference digest is
`71a1631d987a7512372a1d61520993e9f46adede1e8cb32d61dd3d0ed02ef22b`.

## Direct gradient slice

`DensityGradientSlice` also accepts direct stock `gradient` roots, with
the default Overworld anchor context. It supports clamp, repeat and mirrored
repeat on any block axis, and stock vertical anchors for the Y axis. Range,
axis flags, point reads, and X/Z/Y volume output use the density v1 shapes.
The built-in routers and this reader use the same sampler.

The detached test checks all 48 sealed gradient cases (117,189 binary32
samples), including descending intervals. A fresh run of the pinned native
adapter also matches the published strict-math Vanilla hashes for those
cases. Four additional pinned-native cases exercise vertical anchors,
distinct anchors resolving to the same Y, a full signed-int span, and
signed zero. No generated files or new assets are needed to run the Java
test. The adapter does not advertise the complete `density` probe:
router roots, custom settings, other subtypes and nested expressions are
not part of this slice.

## Direct distance-to-point slice

`DensityDistanceSlice` accepts direct stock `distance_to_point` roots
with Euclidean, squared Euclidean, Manhattan or Chebyshev metrics. The
built-in router uses the same sampler. Subtraction wraps in signed 32-bit
coordinates before the result is rounded to binary32, as in the original.
The slice shares the gradient point/volume framing but does not accept
gradients, nested functions or router settings.

All 16 sealed cases (37,230 samples) match the recorded Vanilla result
and a fresh run of the pinned native adapter. An additional pinned-native
case switches among four roots and alternates bounded volumes and point
batches across signed coordinate limits.

## Framed direct density slice

`--density-direct-slice` advertises density v1 for a direct gradient,
distance-to-point, fixed axis slice, or stock marker with the default
anchors. An axis slice can pin X, Y or Z over bounded arithmetic inputs
and a nested chain of slices. Its reported range is the child's range;
it removes the pinned axis from the dependency mask. Point and volume
sampling both use the pinned coordinate. Custom settings, cache
wrappers, named functions, router roots and multi-root requests remain
unimplemented here. Without an explicit density slice the adapter does
not advertise `density`.

The marker roots are `blend_alpha`, `blend_offset` and `beardifier`.
The detached context has neither neighboring terrain to blend nor
structures to contribute density. Their point and volume fallbacks are
therefore 1, 0 and 0, but their axis masks and ranges remain those of
the original markers. The standalone test checks all three sealed
Vanilla cases from both 26.4 and 26.4.1. This does not implement live
blending, structure influence or `blend_density`.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-direct-slice --probe density --gate observe --report target/density-slice.json
```

With only this flag, 84 of 842 cases match the sealed Vanilla corpus
under both `baseline` and `faf2c24c`: 51 gradients, 17 distance cases,
13 axis slices and three markers. The remaining 758 are unimplemented
in this slice. Java needs no local game data; a fresh comparison
against the original adapter additionally needs the verified local
bundle in its [reference checkout](JAVA-ORACLE.md#full-parity-inventory).
This does not close a density gate or enable live terrain generation.

## Unary density slice

`DensityUnarySlice` reads the stock absolute value, square, cube, square
root, half/quarter negative, reciprocal, negate, squeeze, logarithm and
sign transforms. It accepts nested transforms over literals, gradients,
distance (including distance minus a literal), the context-free beardifier,
and known stock normal noise with literal shifts. It keeps the original
point and volume arithmetic, signed zeros, canonical NaN samples and null
ranges for NaI. The built-in router shares the scalar transform kernel.

The standalone test matches all 121 generated unary cases (294,041
samples) against the recorded strict-math Vanilla hashes, also reproduced
by the receipt-verified pinned native adapter. Two further pinned-native
fixtures check nested intervals, signed zeros, and shifted/unshifted
noise across point and volume samples. No custom settings, density registry
references, inline noises, or other expression shapes are enabled.

`--density-unary-slice` exposes this bounded evaluator for one unary root in
the default context. Nested transforms stay within the same supported
input shapes and depth limit. It does not activate the direct-leaf flag.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-unary-slice --probe density --gate observe --report target/density-unary.json
```

The full selected density sweep matches 127 of 842 cases on both references:
121 dedicated unary cases, five generated trees with supported shapes, and
one reciprocal-zero case. The remaining 715 are unimplemented. Using both
density flags gives 195 of 842 matches, with 647 unimplemented; the direct
flag by itself remains at 68. Neither result closes a density gate.

## Arithmetic density slice

`DensityArithmeticSlice` reads stock add, subtract, multiply, divide,
minimum, maximum, clamp and linear interpolation. Roots can use the same
bounded named-noise and leaf inputs as the unary slice and can compose
unary, binary, clamp and `lerp` nodes. At alpha zero (including negative
zero) and one, the sampler reads only the selected endpoint. Otherwise it uses the
original three binary32 operations without clamping alpha. Ranges include
all endpoint intervals and preserve the stock infinite-bound and NaI
rules. Constant-side sampling, signed zeros and point versus volume
results follow the original. The existing compiled router graphs are
unchanged, and the named definitions remain pinned to the stock pack.

The standalone test verifies all 59 generated arithmetic cases
(141,998 samples) against recorded strict-math Vanilla hashes and the
same outputs from the receipt-verified native adapter. An independent
native fixture matrix adds 924 composed expressions and 6,468 samples
around interval bounds, constant order, infinity, NaI and signed zero.
Nine interpolation cases (18,720 samples) match both recorded
strict-math Vanilla and a fresh run of the receipt-verified native
adapter, including a nested interpolation and an infinite-alpha range.
With all eight density flags, 405 of 842 cases match on both references,
up from 396 with no regression. This slice does not enable live generation.

`--density-arithmetic-slice` exposes one supported arithmetic, clamp or
interpolation root in the default context. Custom settings, multiple
roots, density references and unsupported child shapes remain
unimplemented. It is separate from the direct and unary flags.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-arithmetic-slice --probe density --gate observe --report target/density-arithmetic.json
```

Before linear interpolation was added, the selected sweep with the
verified local game bundle in the native checkout matched 68 of 842
cases on both axes: 59 dedicated cases, six other
generated trees, and three division or NaN edge cases. With all three
flags enabled, 263 match and 579 remain unimplemented.

## Rounding density slice

`DensityRoundingSlice` accepts direct floor, round, ceil and truncate
roots over the already ported arithmetic and leaf inputs. Its optional
`multiple` accepts the same stock input shapes. An omitted or unit
literal uses integer rounding; a sampled zero multiple returns the
sample unchanged even when its interval is NaI. For nonzero multiples,
the division and multiplication are separate binary32 operations.

The standalone test matches all 32 sealed rounding cases (76,310
samples), reproduced by the receipt-verified native adapter against
the recorded Vanilla hashes. A further native matrix covers 952
expressions (6,664 samples) with signed zero, subnormal values, ties,
int saturation, NaI, infinities and varying multiples. Nested rounding,
registry references and custom settings are not part of this slice.

`--density-rounding-slice` exposes one supported rounding root in the
default context, separately from the direct, unary and arithmetic flags.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-rounding-slice --probe density --gate observe --report target/density-rounding.json
```

With the verified local game bundle in the native checkout, the selected
sweep matches 33 of 842 cases on both axes (the 32 dedicated cases and
one supported generated tree). With all four density flags, 296 match
and 546 remain unimplemented.

## Power density slice

`DensityPowerSlice` accepts a stock `pow` root with a base and exponent
from the bounded arithmetic expressions. It ports the stock interval
rules for positive, negative and signed-zero bases, finite and infinite
bounds, and NaI. Constant exponent cases use the original binary32
square, cube, square root and reciprocal operations in their original
order; a literal base takes precedence and uses general power.

The standalone test matches all 32 sealed power cases (79,392 samples)
against the recorded strict-math Vanilla hashes and their reproduction
by the pinned native adapter. A native matrix covers 572 more
expressions (4,004 samples) with signed zero, negative and infinite
bounds, fixed and varying exponents, and undefined values. Nested power,
registry references, and custom settings are outside this slice.

`--density-power-slice` exposes a single supported power root in the
default context, separately from the four earlier density flags.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-power-slice --probe density --gate observe --report target/density-power.json
```

With the verified local game bundle in the native checkout, the selected
sweep matches 34 of 842 cases on both axes: 32 dedicated fixtures, one
generated tree and the infinite-power edge case. With all five density
flags, 330 match and 512 remain unimplemented.

## Selector density slice

`DensitySelectorSlice` accepts a `range_choice` or `interval_select`
root over the bounded arithmetic input and branch expressions. Range
choices include their lower bound and exclude their upper bound. An
interval selects the first threshold strictly above the input, so
repeated thresholds do not open a separate interval. NaN takes the
outside/last branch. Metadata includes all known branch ranges and
axis flags, even for an untaken branch. Stock routers use the same
comparisons.

All 13 sealed cases (28,981 samples) match strict-math Vanilla and the
pinned native adapter, including the 17-layer range choice that repeatedly
enters and leaves the selected interval. A native-authored matrix checks
252 additional selectors (29,988 samples) with boundary values, NaN,
repeated thresholds, 64 branches and strided mixed volumes. There is no
nested selector, custom settings, or general density codec here.

`--density-selector-slice` enables replay for one such root in the
default context. Interval thresholds must be numeric, nondecreasing and
one fewer than the number of functions.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-selector-slice --probe density --gate observe --report target/density-selector.json
```

With the verified local game bundle in the native checkout, the selected
sweep matches 13 of 842 cases on both axes. With all six density flags,
343 match and 499 remain unimplemented.

## Named noise and shift slice

`DensityNoiseSlice` evaluates stock named normal noise and the
`shift_a`, `shift_b`, and `shift` functions. Noise offsets can use
literals, another supported noise/shift function, or the two stock
`minecraft:shift_x` / `minecraft:shift_z` references. Those references
also work as roots. Their cache cells are shared within a request and
preserve the original Y projection, packed position lookup, and latest
volume reads. Other density references, inline noise definitions and
general cache nodes are not enabled.

The standalone test checks the 20 dedicated cases and six generated
trees against strict-math Vanilla. The receipt-verified native adapter
reproduces all 26.
Four native-authored cases (1,552 samples) mix direct noise, nested
offsets and both aliases across point and volume calls with and without
caches, with strided volumes and signed coordinate limits.

`--density-noise-slice` enables one supported noise or shift root in the
default context. It does not enable other density root families.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-noise-slice --probe density --gate observe --report target/density-noise.json
```

In the complete selected density sweep, this flag adds 26 exact matches
(64,506 samples, including six generated trees) on both references.
The previous six flags still match the same 343 IDs. With all seven,
369 of 842 cases match and 473 remain unimplemented. Without a density
flag the adapter does not advertise density.

## Old blended noise slice

`DensityBlendedSlice` evaluates stock `old_blended_noise` or the
three built-in Overworld, Nether, and End `base_3d_noise` references.
The existing terrain router shares the same three seeded octave stacks,
binary32 blend, and distinct scalar/volume arithmetic. Its metadata
uses the lower stack's stock range; the aliases use their exact
26.4.1 pack parameters.

The standalone test covers 14 sealed cases (47,545 samples, including
two generated trees) with strict-math Vanilla and the receipt-verified
native adapter. Two further
native-authored cases (420 samples) cover the stock aliases, signed
seed and block limits, and minimum/maximum codec scales. No general
density references, settings or new live generation paths are enabled.

`--density-blended-slice` enables one such root in the default context.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --density-blended-slice --probe density --gate observe --report target/density-blended.json
```

The selected replay confirms that the previous seven flags still match
the same 369 IDs with unchanged hashes. With all eight, 383 of 842
cases match on both references and 459 remain unimplemented. The
adapter still does not advertise density by default.
