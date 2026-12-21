# Low-level Java worldgen and palette kernels

Scope: two production worldgen loops and packed storage, relative to
Java 1567fcb. The native bench comparator is Calcite faf2c24c. Outputs
are checked against the reference, not inferred from speed.

## Feature columns

Copy mutable blocks into the feature owner with one array clone.
Count non-air by summing the AIR bit, avoiding a condition per block.
For the first material write, prime only previously missing heightmaps,
along a single column descent. Empty stock sections have no relevant
height flags. The all-air flag invariant is checked for every stock
block-state ID. Ordinary edits, direct writes, and previously primed
maps retain their existing behavior.

AMD EPYC, pinned logical CPU 6, OpenJDK 21.0.13.1. Two independent JVMs
per mode with order old/new/new/old and 12 recorded rounds each.
FeatureHeightKernelBench (192 column preparations plus height reads)
spent 55.78 → 11.74 ms of thread CPU, with the same witness on all
rounds. The separate 25-center normal End generation benchmark on the
same CPU, before adding the End memo or palette patch, reported 6.70 →
5.84 s in four cold JVMs. Its canonical packet/save witnesses matched.
The former result is not a full generation speedup. A direct native
comparison over three matched standalone decoration cases (End origin,
End far, and Overworld origin) still favored native: 692.6 ms Java to
96.6 ms Calcite per sweep.

A diagnostic forbid-inlining run and disassembly of the C2 body showed
four-way scalar unrolling with integer masks. No claim that this read
loop uses packed SIMD. Forcing AVX2 helped one isolated case but is not
a default: 10.52 ms CPU vs 12.16 ms with default AVX-512 on this host,
not a whole-server result. The End 25-center regular path with the
feature and memo changes also ran on verified Temurin 25.0.2+10; this
small crossover did not beat the default OpenJDK 21. No deployment
flags or required JDK versions change.

## End kernel

A context-local table reuses the seeded island sample for the same
X/Z eight-block section. The integer division is toward zero; the cache
does not use floor division for negative block coordinates. Each slot
compares the full key and can be evicted without affecting the result.
The math and seed calls are unchanged.

Six outer End chunks fell from 3.79 to 2.19 ms CPU each in four alternating
JVMs on logical CPU 0. The central group showed no meaningful change.
The four pinned End terrain cases fell from 34.60 to 24.58 ms per sweep;
Calcite native took 4.34 ms. Therefore improved, not native parity.

## Packed storage

Sequential word validation, tally and repacking avoid indexing or
read-modify-writing every value. Random access uses bounded integer
reciprocal arithmetic in packed palettes. Focused CPU measurements:
3.36× for random packed reads; section restore 1.35–4.44× depending on
palette width. The broader oracle adapter did not improve (72.21 →
74.44 ms in a pinned comparison, native 30.70 ms), and the flat
generator/light/save pipeline stayed effectively unchanged. Do not
generalize the isolated section speedups to full chunk handling.

Run FeatureHeightKernelBench or PaletteBulkBench against the same
compiled Java class trees, on one logical CPU with multiple JVM forks.
Collect output witnesses, warmup and CPU times before comparing. Use
the [acceptance runner](JAVA-PERFORMANCE-ACCEPTANCE.md) for pinned native
round-trip comparisons. The [OpenJDK HotSpot C2 notes](https://wiki.openjdk.org/spaces/flyingpdf/pdfpageexport.action?pageId=20415918)
describe the loop optimizations inspected here.
