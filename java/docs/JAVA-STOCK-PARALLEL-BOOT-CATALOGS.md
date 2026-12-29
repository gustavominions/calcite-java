# independent stock boot catalog reads

Native `0a957126` separates independent immutable resource reads from their
publication, including `registry/load.calx::read_each` / `tag_each` and
`server/boot.calx::read_beside` (CAL-1819, #1766). Java's actual
`OnlineWorldFactory` read its stock catalogs one at a time even though
each consumed an independent view of one verified boot archive.

After the same explicit pinned acquisition and the existing serial
surface/carver/fluid source checks, the nine independent stock consumers
can now run on two bounded, short-lived boot workers. Each uses the same
previous source and decoder: crafting (including station recipes),
advancements, block loot, spawn settings, environment (including the
painting geometry comparison), mining tools, structure assets, jigsaw
pools and structure templates. Futures are observed in the old serial
order, so the earlier error is still authoritative. Both workers are
joined before the completed factory can escape; no world lease, tick,
listener, save, guest or provider work is scheduled.

Only an already-held authenticated boot view, at least two available JVM
CPUs and a maximum heap of at least 600 MiB select this path. The explicit
offline/direct indexed and low-resource paths remain serial. Exactly
two worker threads are used, the profile actually measured; no unmeasured
three/four-worker default or runtime parallel setting is advertised.

Neither the archive pin, existing cache/path checks, resource ownership
nor stock admission changes. Worlds' stock template decoders are
constructed detached and become the existing instance owner after a
successful join. The existing verified bundled Gson reader is unchanged;
no external class-loader, plugin, executable admission, network or
download path is added.

## native input and actual physical output

The independent `StockBootSelectiveZipTest` still verifies the native
10,285-member manifest (10,621,193 raw bytes, SHA-256
`cc29ed0f749a38344ea1a359094de8b9f63f9640c0ea9470357088f0d7f9e3d7`)
with raw, blocked-cache and warm-held readers. Its actual factory language
hash is identical in all modes. The original explicit local acquisition
JFR test also still observes exactly one 64,187,408-byte acquisition.

`StockParallelBootCatalogTest` creates the actual detached serial and
physical cold/warm boot factories. Across the two comparisons, 9,585,640
values/rules/raw bytes match: ordinary/dynamic/station recipe results and
ingredient holder sets, actual advancement source and listener plans,
loot documents/rejection metadata/seeded stock drops, spawn facts,
language/dimension/environment rows, exhaustive loaded mining rule
memberships, structure-set and jigsaw records, and every retained
template's raw bytes and processor definitions. No worker survives either
successful construction. With the same real missing structure asset the
serial/parallel exceptions match; an earlier unverified-registry refusal
also wins over the later missing asset, and all workers join after refusal.

Focused regressions passing: native stock selective ZIP, stock boot
files parity, original/indexed local acquisition, 11,468 native station
lookup/output cases, advancement listener plans and stock loot warnings.

## unprofiled actual factory A/B

Pinned verified local 26.4.1 archive; Linux JDK 21.0.13.1,
CPU affinity 6,7 and `-XX:ActiveProcessorCount=2`,
`-Xms650m -Xmx650m -XX:+UseSerialGC`. Actual JVM maxMemory: 658,898,944 bytes (628 MiB). Three fresh JVMs per version,
alternating A/B/B/A/A/B. The existing actual factory benchmark begins
after both versions have performed the same pinned acquisition and
built the held in-memory places. The blocked-cache path avoids
including disk writes in either version; language requested on both.
All 80 compiled classes of the eleven stock reader sources (including
nested helpers) were recompiled and matched the shared benchmark
dependencies byte-for-byte at HEAD `eb31599`; the original factory
and bundle source files also matched. Only the factory loading schedule
changes between versions.

| | serial | two stock boot workers |
|---|---:|---:|
| fresh JVM 1 | 3606.306 ms | 2596.723 ms |
| fresh JVM 2 | 3194.423 ms | 2884.217 ms |
| fresh JVM 3 | 2863.873 ms | 2261.025 ms |
| median | 3194.423 ms | 2596.723 ms |

Median reduction 597.700 ms (18.71%, 1.230x faster). The ranges overlap
slightly; this is the observed two-CPU factory-load workload, not a claim
about every startup or steady-state gameplay. All six language checksums
are `f3954764a5cf59f349ce9739b2c0b7775d22ecf2368d7bd242b031191560a0fc`.
No additional profiler or test runs are included in these timings.

This ports the real independent-read scheduling boundary in a supported
stock data owner. It is not the native five-part CRC boot.bin serializer,
fingerprint cache admission, arbitrary pack-world cache reuse or all of
CAL-1819; those distinct native pieces remain outside this scoped change.
