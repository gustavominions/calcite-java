# stream stock biome palettes directly

The stock registry is immutable. Resolve its biome ID table once and
stream each selected quart into its section in original X/Y/Z order.
There is no retained chunk-output cache, no reordered climate search,
and no custom registry change. Avoid the intermediate list of biome
strings and repeated StringTag codec calls. The selector for retained
decoration windows reads a single cell for zero-bit sections, and uses
a small bitset of IDs actually present. A larger registry uses the
original scan.

The regression compares 272 columns, 3,988 sections and 255,232 quart
cells including Overworld, Amplified, Nether, checkerboard, custom
registry and outgoing biome history. Exact wire, disk palettes and
ordered storage are checked. The full-height independent 600-column
microbenchmark (200 warmup, three independent forks, JDK 21, CPU 8)
had CPU medians 193.085 → 128.042 ms and thread allocation
28,577,784 → 2,484,984 bytes (-91.30%). All six SHA-256 hashes
matched. The 188 real retained window benchmark passed all 9,999
scheduled feature ranks, and spent approximately 11–23 ms versus
0.96–1.15 ms only selecting biomes after the final validation guard.
These are real production component workloads, not full chunk or TPS
speedups. One-center cold pipeline times overlap.

Compile the benchmark with the stock classes, then compare separate
builds with the same CPU affinity:
`javac --release 21 -cp "$CLASSES" -d "$BENCH" QuartPaletteStreamBench.java`
`java -cp "$BENCH:$CLASSES" calcite.world.QuartPaletteStreamBench 600 200`.
Run `calcite.world.QuartPaletteStreamTest` with compiled test classes.

A separate four-fork, 25-center rank-prefix pipeline with both biome
changes and the ore workspace compared the old batch to the combined
overlay: median wall 13.960 → 13.929 s, CPU 13.895 → 13.870 s,
main-thread allocated bytes per center 43.54 → 41.35 MB, GC time
493 → 416 ms. Each of the 25 canonical per-center records (5,474,142
bytes total) matched by byte comparison. Timing is neutral at this
scale; the full 2.21× batch result was measured on the earlier
unmodified production components, not added to these component gains.
