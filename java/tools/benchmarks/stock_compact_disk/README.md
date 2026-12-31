# compact generated disk palettes

The input is the four generated terrain columns (80 sections) in the pinned
Calx section fixture. The timed region serializes their block sections into
named-root NBT. Terrain generation, biome encoding, compression, and disk I/O
are not timed. `GeneratedCompactDiskTest` separately checks native palette
entries/words, mutations, independent copies, and region-file close/reopen.

Compile `CompactDiskBench` with the same `GeneratedCompactDiskTest` and
`PalettePackLocalTest` on both production classpaths. Run
`calcite.world.CompactDiskBench 700 301` in six new JVMs (A/B/B/A/A/B), with
both resource directories, the same pinned core and a fixed 256 MiB heap.
Each sample checks all encoded bytes against its own reference outside the
timed region; compare the reported digest across all processes.

On Linux, JDK 21.0.13.1, CPU 7, one active processor, versus `213a506d`:

| fresh JVM pair | original p50 (ms) | compact p50 (ms) |
| --- | ---: | ---: |
| A/B | 1.176 | 0.290 |
| B/A | 0.913 | 0.326 |
| A/B | 0.978 | 0.361 |

Median of process medians: wall 0.978 → 0.326 ms; CPU 0.979 → 0.328 ms;
thread allocation 1,252,560 → 807,568 bytes. All six outputs were 55,580
bytes (SHA-256 `1529a20f2c04236ab7e0f89bd29e50d648ba5b040ea1185efcffa358f5e4a211`).
This is a Java-to-Java encoding comparison, not a native or server tick timing.
