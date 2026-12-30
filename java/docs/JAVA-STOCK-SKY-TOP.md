# Native CPU stock sky suffix

The native terrain owner calls `sampler.calx::pre_sky_top` before building
interpolated corner grids. This narrow stock CPU counterpart proves only
a contiguous suffix of whole sections above both the aquifer's
`skip_above` and the sea level. The existing Java fill can leave those
sections as their initial air, with no heightmap or fluid-mark changes.

The authenticated Overworld, Amplified and Large Biomes five-grid
program has a main branch of the same actual source topology:

- The outer minimum is at most its squeezed interpolated main input.
- The source lower slide must select the upper branch exactly.
- The source top slide either selects its negative literal or the
  shallow cave expression. That expression is at most its input, where
  the full source selector interval is proven.
- The old blended source uses its native seed-independent Fbm range
  (`noise.calx::fbm_range`), widened as in
  `sampler.calx::widen_pair`. Each upper arithmetic bound is widened,
  and every corner of the top and bottom planes must be below the
  native `0.0001` margin before it can remove a layer.

This is a proof, not an estimate of a block's density. No raw density is
substituted, no noise operation or f32 order is changed, and a cell whose
prefix cannot be proved keeps its existing evaluation. Nonpositive
finiteness and convex 4/8/4 interpolation preserve the negative sign;
the final squeeze and minimum cannot turn it positive. The Java proof handles a narrower class of graph operations than the
native general interval pass; the exact retained XZ values can tighten
a bound further. Cutoff metadata need not be identical; actual filled
output must be.

As in the native cheap bounds pass, the actual 25 XZ triples (offset,
jagged contribution, factor) are retained by the same fill's private
context. The three SHA-guarded stock body nodes consume those exact
values in the original order: `((gradient + offset) + jagged) * factor`,
quarter-negative, multiplication by four, including zero-first
multiplication. Only the selected direct volume corner owner reads them.
The existing public raw, given, blended, beardifier, legacy, foreign
preset and extreme packed-coordinate routes remain unchanged. No global
cache, arbitrary interval program, GPU execution or device activation.

## Reproduce

The independent CPU helper `java/tools/native_stock_sky_top.calx` is
built beside the pinned native source (with its own local compiler
cache). It reads the official stock settings, calls actual native
`pre_sky_top` and `fill_noise_with_program`, and writes each native
cut/complete terrain body. Run
`java/tools/reference/reproduce-native-stock-sky-top.py` against its
stdout to verify the compact checked-in digest rows, or use
`--write` to deliberately regenerate them. Native source:
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`; compiler
`d41d6e119a66`. This is ordinary CPU generation and does not require a
GPU.

The standalone `calcite.world.NativeStockSkyTopTest` checks all seven
presets, two seeds, three signed spatial footprints including the stock
world edge, and two level clips. It compares the complete native
terrain serialization with Java, checks the raw discarded density
against its unchanged original and verifies every removed block and
fluid schedule. It also evaluates the independent 36 native raw
five-grid frames while the retained XZ fields exist, rather than only
checking the visible fill. The independent native helper returned 84
complete bodies (7,741,440 states, 2,656 ordered marks, 690,944 exact
serialized bytes) and 24 native suffixes. The Java proof admitted 32
suffixes, verifying 1,425,408 omitted f32 values as strictly negative
and bit-identical with/without the retained source. All 891,648
independent native raw f32 values matched. The existing separate
given-corner and physical blended-carver owners also passed.

## Measured owner

Exact original two `TerrainOracle` frames, input SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
JDK 21, CPU 8, Xms/Xmx 512 MiB, ABBAAB, three independent processes per
variant, 100 warm and 50 measured sweeps per process. Every frame
verified the native golden digest (1,824 frames including warm/cold
sweeps). On this shared, variable-load machine:

| | Original Java | Candidate Java |
|---|---:|---:|
| Pooled elapsed p50 | 70.066 ms | 55.542 ms |
| Pooled elapsed p95 | 193.156 ms | 129.058 ms |
| Median process CPU per sweep | 77.2 ms | 66.6 ms |
| Mean process CPU per sweep | 89.4 ms | 66.667 ms |

All three paired process medians and CPU figures favor the candidate.
That is 20.73% less median elapsed time on this actual Java pre-surface
owner (1.261x), not the whole server or a Calx/Java timing claim. The
initial proof-only candidate duplicated source XZ work and was not
promoted. The retained exact source fields are essential to this
candidate.
