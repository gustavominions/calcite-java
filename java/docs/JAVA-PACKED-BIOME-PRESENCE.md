# packed retained biome presence

The biome selector no longer performs a division/indexing operation and dictionary dereference for every cell in mixed quart palettes. A 64-cell noise palette with one storage bit uses its entire word to test presence; two-bit local palettes use masks of the lanes in their two full words. Three-bit local palettes stream valid slots, stopping when all dictionary ordinals have actually appeared. Global palettes stream registry IDs directly into the caller's mask, excluding terminal-word padding. Unused local dictionary keys never count as used. The previous larger/custom registry fallback, validation order, ranks and seed generation remain unchanged. These are bitwise operations on exact representations, not approximate biome detection.

Production tree control: 05f0e259c8e591a487206e616679a8e163355fdd (538873a per integration). Candidate patch: SHA-256 88059adf3e7f0c144217e8ea2ff2302051f4ad7161c5fecb4109c3f1191dfb00.

## selector benchmark

Source: java/tools/benchmarks/PackedBiomePresenceBench.java. Three real Overworld cohorts, 282 decoration windows, 16,200 unique quart sections before overlapping windows reuse (13,331 uniform, 2,440 one-bit, 429 two-bit); no generated width-three or global cases in this profile. Those storage cases were instead exercised explicitly in tests.

A/B/B/A/A/B, JDK21, CPU affinity 3, ActiveProcessorCount=1, Xms160m/Xmx384m. Each independent JVM warms up 32 samples and measures 31 samples; one sample replays 282 windows 32 times (9,024 selections). The input palette generation and independent reference comparison are outside the timed loop.

| fork | wall p50 ms | CPU p50 ms | allocated bytes |
|---|---:|---:|---:|
| A1 | 52.5294 | 52.5225 | 2,412,544 |
| B1 | 11.3250 | 11.2977 | 2,701,312 |
| B2 | 15.8829 | 15.8709 | 2,701,312 |
| A2 | 50.5856 | 50.5287 | 2,701,312 |
| A3 | 51.8830 | 51.6363 | 2,701,312 |
| B3 | 11.9789 | 11.9081 | 2,701,312 |

Median of fork medians: 51.8830 to 11.9789 ms wall (4.33x), 51.6363 to 11.9081 ms CPU (4.34x), median selector allocations unchanged at 2,701,312 bytes. No allocation reduction is claimed. Actual selected ranks match all 282 windows against exhaustive cell scan, 16,321 ranks, SHA-256 b79faac03550e871c971cc1004c45d7d9415dc117c34581316c5d68ec6ba74d3.

## full progressive 25-center control

Four independent JVM runs A/B/B/A, same frozen production classes and rank-prefix harness except candidate packed-selection classes, CPU affinity 3, ActiveProcessorCount=1, Xms256m/Xmx1500m. Full fresh multi-noise Overworld at height 384, 5x5 centers, seed 42; no structures, saved/blended world, players or live networking. All 100 canonical per-center witnesses match the established hash; all four runs have the same rank-prefix job counts, history and residency. Median wall 13.2574 to 12.9688 s; process CPU 13.175 to 12.890 s; main-thread allocation/center 41,148,778 to 40,831,560 bytes. Fork timings overlap; this does not establish a reliable whole-generation speedup.

Same-JVM classloader-isolated byte proof also confirms 25/25 raw witness files, 4,410,790 bytes, exact concatenation SHA-256 16629d913251916537855dc0bb1d25eba314117ea93c07653758dc07bc198fac. Canonical 5,474,142 bytes SHA-256 2eabc3e56da8b617e07d6fb4f1bc637cde6114c1e5bc4baef6d4e5318a7aad20. Byte proof includes packet, framing, saved terrain, sidecars, and reload.

Standalone tests passed: PackedBiomePresenceTest (393,216 random cells plus stale keys, terminal padding, local widths 1–3, globals, custom registry/fallback and shape rejection), RuntimePalettePackingTest, BitStorageWordIndexTest, BitStoragePaletteValidationTest, and QuartPaletteStreamTest (272 columns / 255,232 cells, SHA-256 76722d248702966ed68aa933b155bbdfcbc7c0bfd895ad0d1ec9559bdaaa1976).
