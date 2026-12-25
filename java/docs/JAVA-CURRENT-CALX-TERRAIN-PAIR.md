# Direct current Calx comparison: terrain pair

Goal: Java must match or exceed original Calcite on the same exact output,
not just improve against older Java revisions. This is a direct adapter
comparison of the current audited Java and original Calx source as of
24 December 2026. It is not full chunk generation, lighting, save, or TPS.

- Java `18eaffe52c5d3deba0c8159a4e9c2c0942c352ae`, OpenJDK 21.0.13.1.
- Original Calcite `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`;
  official compiler `ff3db0faa92327a95489169732761d34c24ce9a7`,
  `v0.1.0-nightly.202612241209`, LLVM 23.1.5, release build, clean source.
- Native adapter SHA-256 `0edddc567409746f16ac906a1e70221e5534662fbc7480fbfe6487c1675b9daf`.
- Both pinned to logical CPU 8 on AMD EPYC 9V74, Java fixed 512 MiB heap,
  three independent process forks per implementation, 300 warmup and
  100 measured sweeps per fork with alternating implementation order.
- The two sealed cases are `terrain/amplified-origin` and
  `terrain/overworld-origin`. A sweep actually performs **six full
  384-high terrain fills and sixteen column operations**, not two chunk
  requests. Both use the same CPU terrain oracle boundary, before
  surface/carvers/decorations. Optional GPU generation is not exercised.

The historical `3184491e` corpus's oracle, cases and expected trees are
identical on current native source. The new `0a957126` strict profile
was checked against all 85,976 sealed fixture records (40 reference
files / 66 fixture files); that confirms corpus identity, not that all
85,976 cases were run in this performance experiment. The adapter
verified exact headers/golden digest and raw binary payloads outside
measured round time on every result: **4,824/4,824** matches. Input
SHA-256 `cb4ce3c101468928fb50fb31ab488b2bc897f0b044f99f26e9d863bfdb758321`.
The two result payloads contain 26,972 and 30,004 bytes.

| Metric, per measured sweep | Java | Original Calx |
|---|---:|---:|
| p50 wall | 19.063 ms | 10.603 ms |
| p95 wall | 39.330 ms | 12.603 ms |
| p99 wall | 45.176 ms | 16.633 ms |
| median process CPU/round | 23.0 ms | 10.8 ms |
| median hello startup | 186.23 ms | 2.804 ms |
| median first cold sweep (after hello) | 512.789 ms | 565.867 ms |

The Java median is **1.798× slower**, or 55.62% of native throughput.
It needs 44.38% less median time to reach the current native target.
The tails are further apart, and process CPU is reported separately.
This is stronger than comparing Java against a stale benchmark or
multiplying Java-only optimization ratios. Older `3184491e` historical
receipt remains separate, as the compiler and native source changed.

## Reproduce

Use local clean checkouts of both exact native revisions, the verified
official compiler/toolchain and assets, compiled Java 18eaffe classes,
and the local `calx build --release src/rig/adapter.calx -o ADAPTER`
output. The release receipt includes the source, compiler, binary and
verified compiler/toolchain archive hashes. Do not commit Mojang
assets, executable or generated world files.

```sh
python3 java/tools/bench_current_calx.py \
  --tools java/tools --historical "$PINNED" --upstream "$UPSTREAM" \
  --commit 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0 \
  --compiler ff3db0faa92327a95489169732761d34c24ce9a7 \
  --native "$ADAPTER" --receipt "$RECEIPT" --java "$JDK/bin/java" \
  --classes "$JAVA_CLASSES" --java-revision 18eaffe --assets "$ASSETS" \
  --cpu 8 --case terrain/amplified-origin --case terrain/overworld-origin \
  --warmup 300 --rounds 100 --forks 3 --report "$REPORT"
```

The standard `bench_hot_paths.py --reference 0a957126` can also check
this latest source/receipt directly; the current comparison driver adds
per-frame raw comparison and separates cold startup/first sweep.
Full run timings and receipt are in `java/tools/benchmarks/evidence/`.
