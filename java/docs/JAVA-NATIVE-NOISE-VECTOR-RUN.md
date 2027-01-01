# Optional JDK21 vector noise Y-run evaluator (measured reference only)

The pinned native `worldgen/noise_vol.calx:stack_vol_3d_5x5_core`
evaluates the exact eight-lane gradient and lerp sequence with
independent f32 operations. HotSpot's ordinary scalar Java
volume already prepares each axis, the actual Y-cell runs, and
the XZ partials/gradient Y coefficients. The optional provider
takes only that existing run's numerical terms and vectorizes
eight contiguous Y samples in the current X/Z/Y buffer layout.
Unlike the native XZ-lane transpose, no new transpose is needed
for contiguous Java storage. No permutation lookup, lattice
construction, sampled/cell cache, or other scalar noise owner
changes; this experiment is independent of the rejected rectangle
and prepared-column candidates.

Every lane computes the original XZ partial plus Y product,
then seven lerps with explicit separate Vector API subtraction,
multiplication and addition. The original per-octave accumulation
order is unchanged; no FMA, reassociation, horizontal reduction or
approximation. Active masks select exactly the existing caller's
lanes and only those lanes are stored. Short runs and tails use
the existing scalar loop; nonfinite active accumulators decline
before touching that block and retain the scalar semantics.
Finite scale, coordinate, shape and ordinary stock cave scratch
guards exclude smeared, arbitrary out-of-domain and foreign
owners. The same compiled seeded sampler and original scalar
permutation work remain authoritative.

## Availability, not a global dependency

Verified environment has actual Debian OpenJDK 21.0.13.1+2
runtime/compiler modules, `jdk.incubator.vector@21.0.13.1`,
AMD EPYC 9V74 CPU AVX2/AVX512F, HotSpot `UseAVX=3`,
`MaxVectorSize=64`. The core overlay compiled using the actual
JDK compiler **without** adding the module. The single
optional provider separately compiled successfully using the
standard JDK21 incubator module selection
`--add-modules jdk.incubator.vector` plus ordinary source/target
21, and executed against the core. No unsupported JVM/JIT
flag, new dependency in `src/main`, global Maven/build/CI flag
or native library is used. The opt-in provider checks preferred
vector width before use, otherwise scalar. Executed API-lane
counts below do not assert actual resulting machine instruction
throughput.

Source `2ef49a7c61461939e2e25f1bb54894f6a25eba93`;
pinned native `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
Calx `ff3db0faa92327a95489169732761d34c24ce9a7`,
rig SHA-256
`563b285fe6f16610276dcaa3ee4611f5108a5b4f60f8444bb73c74d87da1a51d`.

Compile/run instructions: [optional provider](../optional/vector-noise/README.md).
The requested flag is
`-Dcalcite.referenceNativeNoiseVectors=true`; default false.
`-Dcalcite.countNativeNoiseVectors=true` enables diagnostic
counts independently, and stays off for timing.
`-Dcalcite.expectNoiseVectorProvider=true` is a test-only explicit
availability assertion, not a server setting.

## Untimed exact native proof

- The actual provider loaded, with 34 existing actual native
  sealed noise volumes, 36,854 exact f32, 20,311 active and
  16,543 untouched poison samples. 36,854 additional nonzero
  accumulated words matched the former scalar route bitwise,
  plus 1,225 signed zero/nonfinite-active fallback controls.
  All-inactive samples remained untouched. The original native
  receipt is shared with the independently certified cell-rectangle
  proof; no additional native source data copied. Of these 34
  cases, 20 actually selected the optional evaluator and 14
  scalar fallback, with 218,776 / 387,418 active octave lanes
  executed by the vector API (7,980 vector-run calls).
- With provider on classpath but module not resolved, and
  separately with module resolved but provider missing,
  both runs verified all of the same 34 f32/mask/accumulation
  cases and used zero vector calls. The same core build serves
  each route.
- Actual six benchmark early-corner stock cuts, with measured
  defaults retained and other optional experiments disabled:
  79,301 / 112,434 active octave lanes (70.53%) enter full
  eight-lane vector blocks, 6,962 run calls. This is a count
  of active API lanes, not all scalar-permutation work and
  not a latency forecast. Short/tail/unadmitted work remains
  scalar. The separate diagnostic flag supplies these counts.
- Existing cave owner 15,996 independent native f32 words,
  2,202 mixed active (735 deep), 1,797 poison, all-inactive
  and bound refusals exact. Existing native sky/full gate:
  84 full frames, 7,741,440 states, 2,656 marks, 690,944 exact
  bytes; 1,425,408 negative/retained raw samples and 891,648
  independent native raw f32 exact.
- All actual 83/83 sealed terrain frames matched native
  metadata, original sealed digests and all 1,105,852 raw blob
  bytes with the module/provider selected.

Proof stdout: `evidence/native-noise-vector-run-proof.txt`.
Run `calcite.world.NativeNoiseVectorTest`,
`calcite.world.NativeNoiseVectorOwnerTest`,
`calcite.world.NativeCaveVolumeTest`, and
`calcite.world.NativeStockSkyTopTest` on the regular core/test
classpath plus the separately compiled provider. The exact
native terrain adapter comparison uses
`tools/verify-native-noise-vector-run.py --help`.
Test the missing-module/provider routes by omitting the
corresponding module option or classpath directory, with
`calcite.expectNoiseVectorProvider=false`.

The preceding proof establishes concrete opt-in execution and
bit-exact source behavior. Counts do not imply elapsed gains;
scalar point and permutation costs and masking/dispatch remain.

## Isolated measurements and decision

Same production baseline `2ef49a7c61461939e2e25f1bb54894f6a25eba93`
plus the identical optional provider/core overlay in both lanes.
Both JVMs resolve the actual JDK21 incubator module, using
`--add-modules jdk.incubator.vector`; only
`calcite.referenceNativeNoiseVectors` differs (A=false,
B=true). Incubator warnings went to stderr, never framed stdout.
All counts are disabled; raw writer and stock material-column
prefix on, prepared-column, compact, shallow-min and cell
rectangles off. Linux shared AMD EPYC 9V74 host, Debian
OpenJDK 21.0.13.1+2. No profiling or additional SIMD variants.

### Complete pinned raw terrain adapter

CPU8 affinity, 512 MiB fixed heap, six independent ABBAAB JVMs,
150 warm / 60 measured sweeps per fork. Same exact two sealed
origin frames (Amplified and Overworld), 747 framed input bytes
SHA-256
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
All 2,544 fork frames plus six preflight frames match original
native metadata and actual 56,976 blob bytes per sweep, SHA-256
`746e934a740881f5a2b3a75c57cfcb940b33595bc42f725e207cd0885634b78e`.

| fork | route | wall p50 ms | wall p95 ms | mean process CPU ms/sweep |
| --- | --- | ---: | ---: | ---: |
| 1 | scalar | 22.789 | 36.982 | 25.500 |
| 2 | vector | 22.927 | 36.111 | 25.000 |
| 3 | vector | 22.154 | 29.881 | 23.167 |
| 4 | scalar | 23.274 | 46.524 | 27.833 |
| 5 | scalar | 22.628 | 35.962 | 24.500 |
| 6 | vector | 22.145 | 42.225 | 26.333 |
| pooled / median fork CPU | scalar | 22.865 | 41.465 | 25.500 |
| pooled / median fork CPU | vector | 22.409 | 41.525 | 25.000 |

Pooled p50 wall -1.99%, p95 +0.14%, median fork mean process CPU
-1.96%. Adjacent p50 wall changes +0.61%/-4.81%/-2.14%; process
CPU -1.96%/-16.77%/+7.48%. Mixed pairs, no robust full benefit.
Process CPU is aggregate procfs over per-fork measured sweeps,
not per-frame percentiles.
All 360 timings and CPU results:
`evidence/native-noise-vector-raw-ab.json`, SHA-256
`84cd9271cc06c8269454a7f6de8a6d521f33af59f1d8bca3f485f74de335c65e`.

### Broad long-warm actual terrain owner

Use the existing `NativeCaveVolumeLongWarm` harness, 48 full
pre-surface chunks per batch with the same three stock
Overworld-family models. CPU7 affinity, fixed 500 MiB heap,
SerialGC, ActiveProcessorCount=1, assertions enabled. Six fresh
ABBAAB JVMs, both with the same module, 30 warm and three timed
batches each. All 198 batches (9,504 actual chunks), entire
states, heights, ordered fluid updates match exact digest
`c428c3945547b4a4f24f169e777632940d9da227b242d6f8aa3d6f264eb1d37e`.

| fork | route | wall p50 ms | main CPU p50 ms | process CPU p50 ms | allocated bytes p50 |
| --- | --- | ---: | ---: | ---: | ---: |
| 1 | scalar | 99.512 | 90.151 | 100 | 40918656 |
| 2 | vector | 101.332 | 92.933 | 100 | 94916992 |
| 3 | vector | 103.588 | 98.357 | 110 | 89657472 |
| 4 | scalar | 91.318 | 89.500 | 100 | 40918656 |
| 5 | scalar | 95.209 | 90.550 | 100 | 40918656 |
| 6 | vector | 116.271 | 102.089 | 120 | 89657472 |

| per 48 chunks | scalar p50 | vector p50 | scalar p95 | vector p95 |
| --- | ---: | ---: | ---: | ---: |
| wall ms | 93.121 | 103.932 | 105.373 | 117.803 |
| main CPU ms | 90.049 | 98.357 | 98.927 | 102.295 |
| process CPU ms | 100 | 110 | 110 | 120 |
| allocated bytes | 40918656 | 89657624 | 40918808 | 94917144 |

Pooled p50 wall **+11.61%**, main CPU +9.23%, process CPU +10%,
caller allocation **+119.11%**. All adjacent wall pairs regress
(+1.83%, +13.44%, +22.12%) and all main CPU pairs regress
(+3.09%, +9.90%, +12.74%). The OS process CPU counter is coarse
10ms increments. Broad p95 is the maximum of nine observed
batches per lane, not a reliable general tail-throughput claim.
The higher measured allocation is an observed cost, not proof
of which individual Vector API objects or compiler phase caused it.
All 18 measured observations and six warm receipts:
`evidence/native-noise-vector-broad-ab.json`, SHA-256
`52b2a78e276ad23b9c73c338e2f2b4ac3e709eb3c27fcb1f5fafa032b5c65c7f`.

Reproduce on a matching stock Java classpath including the
separately compiled optional provider:
`taskset -c 8 python3 java/tools/bench-native-noise-vector-raw.py
--native PINNED_NATIVE --adapter PINNED_ADAPTER --classpath JAVA_CP
--assets STOCK_ASSETS --tools java/tools --report RESULT.json --cpu 8`.
Compile the existing `java/tools/NativeCaveVolumeLongWarm.java`
on that same classpath, then
`taskset -c 7 python3 java/tools/bench-native-noise-vector-broad.py
--classpath BENCH_CP --work OUTPUT_DIR`.
The drivers require exact native raw or entire broad batch
outputs, not a hash-only replacement of the native raw gate.

**Decision:** retain only the optional exact JDK21 source
reference; never require its module globally or promote this
performance candidate. Actual API-lane coverage (70.53%)
does not overcome measured mixed raw results and substantial
broad time/allocation regression. Do not pursue additional SIMD
variants from this experiment. No fresh timed Calx baseline,
whole-server latency or TPS claim.
