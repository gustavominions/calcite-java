# Current original Calcite CPU oracle performance

The previous pair benchmark compared an older Calx build. This measurement
uses original Calcite **0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0**
(main at retrieval). Its checked-in Calx minimum pin is
**ff3db0faa92327a95489169732761d34c24ce9a7**. The compiler is the official
[v0.1.0-nightly.202612241209 release](https://github.com/ellipog/calx/releases/tag/v0.1.0-nightly.202612241209),
whose Linux x64 compiler archive SHA-256 is
`0a8fa6e34b6e32cadb859d37a37a6e8c84da721717549af7ef2d41731a9b98e3`
and LLVM 23.1.5 archive SHA-256 is
`c25411b751b040134c0f7612e36a466d561bc9ffeddfd6a5f0de6ff9d2b2e6d9`.
Both matched the public release asset digests. A clean original source
checkout was built with `calx build --release src/rig/adapter.calx`;
the resulting binary's SHA-256 is
`0edddc567409746f16ac906a1e70221e5534662fbc7480fbfe6487c1675b9daf`.
The build receipt records the actual compiler, not the historical d41d6e11.

Original source was different from the historical profile 3184491e but the
`oracle`, `cases`, and `expected` Git trees matched byte-for-byte:
`5f827053ebef3b7f6290a5100f4a48e4eda6640e`,
`dc3944f84df544065a27bd99b9057fbae39cc30f`,
`dd27aa62611badb9c00afad36cb8a1cd978b41ba`, respectively.
The historical strict corpus manifest/profile was independently verified
against all reference and fixture files. No native GPU path is used by these
detached CPU rig probes. No network, live clients, auth, or running server
are involved.

## Exact terrain pair (historical workload)

Java perf-hot-paths revision 18eaffe, Microsoft OpenJDK 21.0.13.1, Linux
x86-64 AMD EPYC 9V74, same one logical CPU (8) for both adapters. Java
`-Xms512m -Xmx512m`; 300 untimed rounds, 100 timed rounds, 3 fresh processes
each, alternating execution order. Before and after the measured interval
each adapter executes a verified sweep. Every warm and measured frame is
also verified outside the measured exchange interval. Raw payload bytes and
canonical JSON output agreed across all **4,824** frames, including all
600 measured rounds. Published golden SHA-256 per case and raw payload
sizes are in the machine-readable receipt.

The ordered input is amplified-origin followed by overworld-origin. Each
contains three full 384-block-high terrain volume fills and eight base
column queries. The pair is **six fills and 16 column queries**, not a
per-chunk latency. Input stream SHA-256:
`cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`
(the same historical input stream).

| Exact same pair | Java | Current original Calcite |
|---|---:|---:|
| Elapsed median | 19.063 ms | 10.603 ms |
| p95 | 39.330 ms | 12.603 ms |
| p99 | 45.176 ms | 16.633 ms |
| Process CPU/round, median fork | 23.000 ms | 10.800 ms |
| Cold hello, median fork | 186.227 ms | 2.804 ms |
| First verified sweep, median fork (after hello) | 512.789 ms | 565.867 ms |

Java's warm elapsed time was **1.798×** the current native time, or **55.62%**
of its throughput for this exact adapter workload. Equal performance would
require reducing Java's median by **44.38%**. This is neither the full
server tick rate nor proof of full feature parity. Cold hello and first
sweep are separate phases; do not sum medians as a paired statistic.

### Reproduce

Acquire the exact two public source checkouts, official verified compiler
and toolchain, and the game's pinned server bundle locally. Put a symlink
to the verified server bundle at `oracle/jars/server-26.4.1.jar` in the
native checkout; the native rig verifies the bundle. Extract the Java
surface/carver assets using the existing tools and that same bundle.
Build the selected Java revision with its existing build script and
the exact original adapter above.

The existing `bench_hot_paths.py` can reproduce the same selected inputs
under a verified current reference profile. The separate
`compare_current.py` diagnostic runner additionally verifies every frame
and records cold sweep latency. Example (replace environment variables
with local absolute paths; no private data distributed):

```sh
python3 "$JAVA_CHECKOUT/java/tools/compare_current.py" \
  --tools "$JAVA_CHECKOUT/java/tools" \
  --historical "$HISTORICAL_CHECKOUT" --upstream "$ORIGINAL_CHECKOUT" \
  --commit 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0 \
  --compiler ff3db0faa92327a95489169732761d34c24ce9a7 \
  --native "$NATIVE_ADAPTER" --receipt "$NATIVE_RECEIPT" \
  --java "$JAVA_HOME/bin/java" --classes "$JAVA_CLASSES" --java-revision 18eaffe \
  --assets "$EXTRACTED_ASSETS" --cpu 8 \
  --case terrain/amplified-origin --case terrain/overworld-origin \
  --warmup 300 --rounds 100 --forks 3 --report terrain-current.json
```

The compiler/archive hashes above identify the verified artifacts; the
adapter hash identifies the local build, not a downloaded binary. A separate
rebuild has its own receipt. All performance ratios compare processes on
this host. The historical native compiler binary was unavailable from its
old release endpoint, so no past timing was substituted for current data.

## Full decoration oracle (four distinct worlds)

Features probe v10, same source/compiler/Java revisions, asset suite and
affinity. Four cases in sealed golden order:
`decorate-amplified-origin`, `decorate-overworld-origin`,
`structured-igloo`, `structured-shipwreck`. Each asks for one operation
on a 3x3 full-height region. The cases have different world keys (seed,
settings, biome source); native `WorldgenCache.select_world` drops its
per-world biome, starts and plain/structured base maps between them.
Immutable metadata caching remains available on both implementations.
The probe emits nine region columns, generation heights and marks, and
structured final heights/ordered ticks/entities/POIs as specified by each
case. It is unlit and not an owner-save/reopen or client benchmark.

A preliminary 1 warm / 2 measured x2 forks run gave Java/native elapsed
ratio 6.72x; a 10/10 x3 run gave 2.98x while Java was visibly still warming.
Neither is the long-warm result. The independent long-warm run used
**40 warm rounds, 15 measured rounds, three independent processes per
implementation**. All 1,368 result frames were exact; input SHA-256
`0817ac7046a941e0fcf6f5b11362144a9c7f33240ae4ab605468730d5e68ad2d`.

| Four-world sweep | Java | Current original Calcite |
|---|---:|---:|
| Elapsed median | 419.206 ms | 177.517 ms |
| p95 | 638.948 ms | 263.446 ms |
| p99 | 899.335 ms | 475.630 ms |
| Process CPU, median fork | 446.667 ms | 187.333 ms |
| Cold hello, median fork | 3,597.400 ms | 2.904 ms |
| First verified sweep, after hello | 5,174.885 ms | 981.736 ms |

Fork medians were Java 419.2/436.8/413.3 ms and native
176.2/176.2/178.8 ms. Java first-half versus second-half medians no longer
fell consistently across forks (419.2/426.7, 439.2/428.5, 396.6/469.4 ms).
The single-adapter CPU was pinned, but other cores on the host were not
fully quiescent; tail values have appreciable variation. This is an
observed long-warm baseline, not a universal steady-state bound.

| Individual case median | Java | Native | Raw bytes |
|---|---:|---:|---:|
| amplified | 90.696 ms | 42.157 ms | 258,324 |
| overworld | 76.614 ms | 41.213 ms | 290,756 |
| igloo | 181.018 ms | 67.311 ms | 209,763 |
| shipwreck | 59.585 ms | 24.934 ms | 242,752 |

The ratio for the complete sweep was **2.362x** (Java/native elapsed),
equivalent to 42.35% of native throughput. Reaching parity would require
a 57.65% reduction in Java's median sweep. Do not combine independent
per-case medians to reconstruct the sweep or apply internal Java-only
benchmarks as a native comparison. This is not TPS.

Use the same command above with measured per-case timing driver
`compare_features.py`, add verified feature-facts, structure assets and
bundle in the asset directory, change case selectors to
`features/decorate-amplified-origin`, `features/decorate-overworld-origin`,
`features/structured-igloo`, `features/structured-shipwreck`, and
`--warmup 40 --rounds 15 --forks 3`. The driver passes the existing
`--features-stock-slice`, `--structure-assets`, and `--vanilla-bundle`
adapter flags; no asset contents are published.

Source inspection identified one follow-up candidate for after the
source-port integration: the native CPU features probe computes the 5x5
quart neighborhood once and supplies it to all nine terrain fills and
decoration. In Java the detached shared-case path has an explicit quart
view; ordinary independent cases can repeat quart sampling across terrain
and decorator preparation. No speedup or change is claimed here. Test
an exact fresh, non-retained view separately after source-port parity,
preserving the fixed-biome fast path, ordering and clamping.

Raw receipts: [terrain pair](evidence/current-pair-18eaffe.json) and [four-world sweep](evidence/current-features-long-18eaffe.json). The Python drivers are in `java/tools`.
