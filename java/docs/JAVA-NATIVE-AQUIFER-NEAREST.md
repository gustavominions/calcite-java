# native two-first aquifer selection

The pinned Calx aquifer searches for the first two packed distance keys
with `aquifer_nearest12` in terrain_fast.calx, and asks
`aquifer_next12` for the third and fourth only as pressure/flow needs
them. Java's ordinary stock TerrainAquifer previously maintained a
sorted four-entry object-array at every mixed-band voxel, even when
the native first/second similarity returns immediately.

The Java counterpart retains the same packed i32 distances, reverse
source-index tie key (15-i), and all twelve keys in local owner
scratch. It reduces the first two by the native minimum rule, learns
the same selected cells in the existing order, and finds the next key
strictly greater than the previous key only when needed. The uniform
band and water-over-lava guards, status owners, flow marks, and
blended/legacy paths are unchanged. No result or status cache is added.

`AquiferNearest12Test` directly streams 65,536 native SIMD quartets
(262,144 packed keys), including 8,192 complete twelve-way ties.
The original and changed physical stock terrain SHA-256 agree for
98,304 cold-reopened states
(`f1dc73f0ee095b62210d94364dd0d64ae66483346797c7da7db0dc17d6293e3a`).
The existing NativeAquiferBandsTest also retained its native digest
over 860,160 queries and 5,032 marks, including legacy and blended
controls, and NativeFillReferenceTest retained 626,688 raw/decoded state
comparisons, 981 aquifer cells, 20 ordered marks and 14,040 subsequent
carve queries across seven presets.
Reproduce the native keys with
`java/tools/reference/reproduce-native-aquifer-nearest.sh <calx-checkout> <compiler> | gzip -n -9`.

## paired actual-owner measurement

The first separate-JVM run showed a warm aquifer gain, but the twelve
chunk wall timings were noisy and its medians went 262.868→280.824 ms.
That run alone was not a performance acceptance. To isolate scheduling
and JIT startup, the stronger test used three fresh JVMs, two separate
classloaders and independent identically seeded owners in each, CPU 8,
JDK 21, -Xmx750m and one active processor. Every fork warmed six paired
aquifer/terrain runs, then measured seven alternating A/B pairs.
All 21 pairs agreed on the stock aquifer and whole-terrain checksums.

| scope | original wall ms | changed wall ms | original thread CPU ms | changed thread CPU ms |
| --- | ---: | ---: | ---: | ---: |
| actual stock aquifer (3,538,944 queries) | 124.429 | 74.150 | 123.999 | 74.133 |
| actual stock Overworld fill (12 complete chunks) | 141.133 | 131.110 | 139.710 | 128.483 |

The paired median elapsed ratios were **1.673×** for aquifer and
**1.0753×** for the complete chunk batch. Aquifer won all 21 wall/CPU
pairs; complete terrain won 17/21 wall and 16/21 CPU pairs. The first
fork's aggregate full-wall median was not favorable, so these are
portable workload-specific measurements, not a guarantee of the same
gain across hardware or server TPS. The thread CPU measurements
separately show that the gain is not just scheduling time.

The standalone `AquiferNearest12Test bench` runs the separate-owner
measurement. The stronger paired harness sources are in
`java/tools/bench-aquifer-nearest`. To repeat with independently
compiled original and changed classes, compile NearestPairSession
against either build (separate session output directory), compile
PairRunner separately, and launch:

```sh
taskset -c 8 java -Xmx750m -XX:ActiveProcessorCount=1 -cp RUNNER PairRunner \
  "SESSION:ORIGINAL_CLASSES:RESOURCES" "SESSION:CHANGED_CLASSES:RESOURCES"
```

Run three fresh forks; swap classpaths rather than rebuilding between
measurements. This benchmark does not modify or install anything in
the live generator.
