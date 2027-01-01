# GPU world generation configuration boundary

Original Calcite D2619 (`src/server/config.calx`, `src/gpu/service.calx`,
`docs/decisions/D2619.md`) introduces calcite.properties
`gpu-worldgen=off|pregen|always`, with absent or unrecognized mode treated
as off, and `gpu-worldgen-device` (name substring, empty by default).
Java parses the same exact case-sensitive values and device text. A request
for pregen or always produces one startup notice that Java still generates
chunks on the CPU. Default/off/unrecognized values remain silent, as no
card was requested. No settings are rewritten.

This is configuration compatibility and explicit unavailable-backend fallback,
not a GPU acceleration implementation. The Java server does not start a GPU
helper, load OpenCL, accept external terrain values, or imply that a device has
been validated. Biomes, base fill, surface, carvers and all remaining worldgen
continue through the existing CPU path. The native GPU implementation still
requires program translation, actual device execution of the numerical
proof, two independent card results, initial and sampled CPU checks, nonblocking ticket ownership,
driver-process recovery, and shared fault verdict before adoption.
No speedup or GPU parity is claimed.


## Offline mathematical reference

Java now ports the CPU side of `src/gpu/proof.calx` as
`NativeWorldgenNumericProof`: 6,000 little-endian question rows and twelve
64-bit answer lanes per row. The fixed corpus reproduces the NaN payload
and sign convention from Calx `d41d6e119a66` release x86-64-v3's
`0a957126` source. Independently executed native questions and answers
(720,000 bytes) exactly match Java; the pinned SHA-256 values are
`98e9e30a749ea0e2f8f64abaeb776b6a0d2dd0fdcbe9ec0cdd0a9c1996f88110`
and `98fc58a18df181f5182cbf663f06d6caf102a3a7e5391ebad6e11df078e677ee`.
`NativeWorldgenNumericProofTest` also accepts the combined actual native
question/answer file as its one optional argument for bytewise comparison.
The reference does not change default generation or admit any external
terrain values or device results. No GPU driver, proof activation,
throughput, or fault-verdict claim follows from CPU equality.


## Offline stock plan layout

`NativeWorldgenPlan` ports the little-endian `gpu.plan.Plan` data encoding,
including the opaque UTF-8 source/options, constants, once/per-chunk
buffers, ordered pass descriptors, outputs and batch limit. The standalone
reader is bounded and rejects trailing or noncanonical records. It has no
execution or terrain admission entry point.

`NativeWorldgenPlanTest` round-trips 503,023 native serialized plan bytes
from all seven stock generators, with 689 permutation layers, 508 axis
table bindings, 45 pass descriptors and 281,328 result bytes matching the
Java CPU corner/fill receipts. The non-aquifer fill reserves the same
unused final word as native `GridProgram`. The fixture uses the dummy
block-state facts of native `test.gpu_vanilla`, not a device or shader
correctness proof. The complete binary fixture envelope has SHA-256
`fa624b259a2ebdde1ff06eb4bb1f69e195a8cbaf79258a09a6edfe4de57e1134`.

To regenerate from the pinned native source in a temporary checkout, copy
`java/tools/native_worldgen_plans.calx` into
`src/test/native_worldgen_plans.calx`, then build it with local Calx
`d41d6e119a66 --release`. Run the resulting CPU-only emitter with the
verified local 26.4.1 vanilla server JAR as its only argument. Its stdout
is the uncompressed fixture; the test accepts that file as an optional
argument or uses the bundled gzip copy. No generated source is ever run
or provided to a driver by Java.

The CPU plan reference also binds the native permutation tables, all six
raw layer metadata numbers, the two aquifer seed words and every table's
layer/amplitude/scales to the Java `TerrainNoise` instances reachable
from the selected stock density/surface/aquifer roots. This includes the
three actual blended FBM stacks and the End's simplex lattice. A different
seed or graph is refused; no supplied plan becomes a terrain source.

`NativeNoiseLayers` produces the native `axisy` and `axes` integer/f32
buffers (IDs 6, 7, 8, 9) from those immutable bound stocks. For each of
the seven presets the oracle checks a signed ordinary chunk and a distant
chunk near the coordinate wrapping boundary: all 154,952 raw words
(619,808 bytes) equal independent Calx CPU arithmetic, SHA-256
`9538f6e067b655eceac9b0840d17b79d9bade3916c48f43b1a891069295b0f10`.
Run the same native fixture emitter with a second argument `axes` to
regenerate this binary transcript; the Java test accepts the resulting
file as its optional second argument after the original plans envelope.
This remains an offline CPU data-layout reference; it does not produce
or run shader code or alter the ordinary sampler's dispatch.

The Java stock compiler now emits the complete native `edge`, `blocks`
and `across` source suffix from the selected root DAG, including native
float literal spelling, scoped conditional lowering, right-side interval
bounds, clamped loop dimensions and packed fill offsets. Across all seven
stock plans the emitted 16,241 UTF-8 bytes equal native `translate`
byte-for-byte (SHA-256
`baf06ee878c168c82fedcd45cf8662910ed0fb95a229a665ad17c5019391013b`).
The local root compiler order, rather than global multi-preset Java node
indices, also fixes the Overworld and Large Biomes corner order. All
20,307 actual native Program `corner_values` f32 words now match the
Java CPU corner prefixes, including signed-zero bits (81,228 bytes,
SHA-256
`605aca2a985c6ae7f72ce99b9356a7fb522a585587c98915ecde203311bd83ca`).
The native fixture emitter's `corners` argument reproduces this last
transcript, and the test accepts it as an optional third file argument.
This is the inert stock post-interpolation lowering subset only: corner,
aquifer and other source compilation, actual OpenCL execution and device
admission are not claimed.

The inert lowering of `columns` and `corners` now additionally covers
the complete stock single-grid DAGs (Nether, End, Caves, Floating Islands),
using the real clamped gradients, lazy constant-first lerps, three
blended FBM stacks and End's isolated flat simplex column. Native noise
spans and table starts bind to the actual compiled Java noise instances;
foreign instances and ambiguous spans are refused. All 7,343 generated
UTF-8 bytes equal native `translate` (SHA-256
`7330c030551aa64831f947aff6426859b2bafe222669170d25b079b5fc55e94e`).
The four direct aquifer sampler functions `wall`, `flooded`, `spread`
and `lavas` are also emitted from the actual stock graph and verified
native layer spans for Overworld, Large Biomes and Amplified:
2,751 bytes, SHA-256
`2cd82bf967ac08c25fb6e94df3ba4efa9688142900cc8f4a097c9e386160c914`.
The stock-specific exclusion / surface compiler is covered below. The Java text is never sent to
a driver, compiled as a shader or used to select a device.


The selected stock compiler now also lowers the three multi-grid
Overworld variants. The native first-use table spans, flat column
hoisting, lazy conditional/min/max/product arms, branch-local names and
spline coordinate mappings are reconstructed from the real Java DAG.
Its Hermite curve functions are deduplicated in native postorder,
including the original interval bounds where used by the text emitter.
All seven complete `columns/corners` bodies now match native
`translate`: 51,230 source bytes, SHA-256
`2e35ca9b6bb2ba0d6130d622f70ff15188afc08d26f4d270e15defc4706cc2be`.
All native curve declarations in the three Overworld plans also match:
56 Overworld, 56 Large Biomes, and 58 Amplified functions, 131,524
source bytes, SHA-256
`a6a890bd34051315b929412d32ce447e40a8d391e27ca1b4f3ec385de3d97007`.
The combined test also rechecks the old single-grid bodies and direct
aquifer functions.

The final stock-specific emitter lowers all five aquifer point functions
and the `FindTop` surface function using the actual selected graph.
It preserves point-versus-volume rounding, the exact lazy branch names,
first-use flat-column hoisting, the upper bound and the native descending
surface scan. Exclusion and surface functions total 10,953 matching
source bytes, SHA-256
`da78785b95b6830a1f66f28ae3be3018a5f0f0ad2ad2d9ec27d8aa2998b34e42`.
The retained native arithmetic templates and independently derived stock
extent/material facts are combined with the existing spline, column,
corner and fill lowering. All seven complete source texts from native
`translate` match, 267,384 bytes SHA-256
`88378cf5b7adab36071495209b406bcfdfab9719db7a6c6140e252f49f0554f1`.
This covers the complete emitted text for the seven verified stock
presets at the pinned fixture, with distinct checks for each selected
source and its full stock material/layout facts. The same lowered graph
can also be used to construct the plan independently, as described below.
General data-pack translation, actual device proof and execution, and
live admission remain separate. No shader execution or compilation is
invoked by this source comparison.

The Java-only stock construction derives the original noise-owner order
from the same verified vanilla archive as its density graph. Native
`Functions.pass_one/prepare` compiles a cache's input before the enclosing
root; Java's compact graph has erased those wrappers. The extractor's
`--native-noise-order --terrain --blend` mode retains only these ordered
existing DAG node IDs (194 compressed bytes), not a native plan, any
numeric results, seed constants or source text. The Java owner verifies
each listed node is reachable from its selected stock density/aquifer
roots and every reachable noise owner is covered.

`NativeNoiseLayers.Construction` writes fresh permutation and layer
constants from actual seeded Java samplers, with the two native aquifer
seed slots, and records the original writer's first-use corner-table
spans. The complete source, pass order, arguments, byte strides, scratch
sizes and batch cap are then assembled without reading a native plan.
The original strict native-plan reader and independent CPU axis/corner
reference remain separate validation routes.

Fourteen complete plans (seven presets, seed 3070 and signed seed
-730301232145667) match native CPU `translate/Plan.write` exactly, totaling
1,006,046 bytes. The second seed alone covers 503,023 plan bytes and has
SHA-256 `c686b82435b6e5dd7c00cc921f0a6e4f5462c55150c4613f76e22a0a46478782`.
The optional fourth Java test argument accepts that second native fixture
to compare every byte, not only its pinned independent digest. Generate
the reference with the local verified native CPU oracle and arguments
`<verified vanilla jar> plan -730301232145667`. Neither constructor nor
test opens a device, compiles a shader, launches a helper, or chooses a
server runtime path.


The independent stock constructor also covers native
`translate(facts:none)`, the actual corner-only variant when block fill
is not described. Its precompiled noise owner order is unchanged, but
its aquifer seed slots are all zero and it omits fill-function lowering,
all three fill scratch buffers, material/cell passes and packed-block
results. The Java producer returns the matching owner-bound CPU corners,
not detoured through material generation. Its 25 passes across the seven
presets describe exactly 81,228 result bytes (20,307 raw f32 words),
matching both the native CPU corner reference and the complete-fill
corner prefix. The seven independently constructed native corner-only
plans total 450,394 matching serialized bytes, SHA-256
`b5ab78902a43ad2247117936d54df0d03edc3eaf43d0684e9eaa8b4a7359c1fb`.
The native CPU oracle accepts `<verified vanilla jar> corner-plan`; its
optional fifth Java test argument checks all the native fixture bytes,
while the ordinary test checks the same native digest. The reader
rejects a corner-only layout presented as full fill, the reverse,
nonzero aquifer seed slots, and receipts bound to a different world extent. These plans
remain inert: the producer gives only CPU-owned words, not a device
result or an admission change.

### Clipped stock dimensions

Native `card_terrain` calls `terrain.clamped` before `gpu_program.translate`.
A world's section-aligned bounds need not equal the stock noise settings:
the low bound is the greater of the two bottoms and the high bound is the
lesser of the two exclusive tops. Java's existing CPU fill takes that
intersection. Its offline plan compiler now uses the same intersection for
both corner-only and full plans, including the prefix, vertical sample
count, aquifer rows, scratch/result strides and batch cap. No overlap
produces no plan. A full CPU receipt is still bound to its original
generator, chunk and **world** bounds, not just to its clipped grid.

The independent native CPU witness uses the seven original settings at
seed 3070 and chunk (-3,5), and world bounds (bottom,height) (-32,96),
(-96,128), (96,288), (1024,16) and (-128,16). Of 35 requests,
21 yield 21 full plans and 21 corner-only plans; 14 are disjoint.
The 1,508,886 full-plan bytes, 1,351,150 corner-plan bytes and 91,172
actual native CPU corner bytes were compared byte-for-byte. Including
frame labels and bounds this is 2,952,460 bytes, SHA-256
`cdf243dca223b26013b8e73ad6ff89b85e93ae939ac88f549e9829255b23fe98`.
All 17 attempts to substitute a different outer extent with the exact
same clipped noise extent for a full receipt were rejected.

Reproduce using the pinned native source `0a95712650ed9b8e`, compiler
`ff3db0faa923` and local verified 26.4.1 JAR (SHA-1
`20079a472e74225dc17f924ae69eb7710b372f58`). In an isolated native
checkout copy `java/tools/native_clamped_stock_plans.calx` to
`src/native_clamped_stock_plans.calx`, build it with `calx build --release`
and run it with the JAR as its only argument. Pass the resulting stdout
file to `calcite.world.NativeClampedStockPlansTest` for direct comparison;
without an argument the test checks the pinned transcript digest. The
existing nominal shapes keep their original full and corner-only plans.

This fixes the CPU translation's geometry for the seven existing stock
graphs only. No custom graph, new runtime path, card execution, external
terrain result or speed improvement is claimed.
