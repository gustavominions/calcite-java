# stock CPU fill cross-consumer

This is an independent cross-language execution of D2619's CPU consumer,
not a GPU or externally supplied production chunk backend. The Java test
`NativeGivenFillCrossTest --receipt FILE` generates the real stock
`NativeTerrainFill` words, corner prefixes, 2-bit state/mark/height
layout, and prelearned aquifer cells. It also checks the existing Java
consumer against independently generated ordinary terrain and evaluates
every subsequent density-zero carving position.

In a temporary native 0a957126 checkout, compile
`java/tools/native_stock_fill_given.calx` as a local Calx release
standalone program. Run from that checkout with the generated receipt
path as its sole argument and the verified original stock bundle in
`oracle/jars/server-26.4.1.jar`. It independently constructs the native
compiled shapes and `translate` layout, checks `could_be_given`,
consumes the words via actual `fill_given`, generates a completely
independent ordinary `fill_noise_with_program`, and checks `same_fill`.
This includes native packed states, both heightmaps, native column maxima,
ordered marks and the CPU-learned aquifer status bank, not just Java
round-trip bytes. It then queries `carved` and `schedules` for every
position, comparing the native given and ordinary aquifers and checking
`knows` after these additional cells are learned.

Seven stock noise presets with two signed seed and chunk cuts each:
14 complete CPU fills, 140,664 packed words, 1,890 cell status entries,
950,272 density-zero carving queries and 3,628 schedule marks.
Receipt SHA-256:
`a54e988792a9f79ad076185cdb3dd9773e1e9d1374f92d33d16224930b857411`.
Native carving stdout SHA-256:
`846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11`.
The Java test accepts that stdout file for per-position comparisons,
or checks both pinned hashes without arguments. No native-generated
fixture or receipt is embedded in the repository.

Java's reference remains CPU-only and owner-bound. Native's ability to
consume the independently generated receipt does not grant permission
to use unverified card output, change the normal generation path, start
a helper or advertise GPU support. No throughput claim follows.
