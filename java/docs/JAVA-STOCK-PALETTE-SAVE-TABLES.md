# Shared stock palette payloads

`storage/chunk.calx::SaveTables.build`, `SaveCache.with_tables`,
`put_palette_entries_cached`, and `ChunkData.write_bytes_cached` avoid repeatedly
constructing palette-entry maps and serializing their NBT in the native
ordinary chunk saver. Java's stock `ChunkSectionNbt.withPalette` now shares
lazy, immutable entries by the **identity of the pinned stock registry and
state/biome ID**, with separately encoded mixed-palette string wrappers. The
Java representation still exposes precisely the original immutable string or
compound tags and preserves property and palette order. The fixed ID tables
are populated only by actual stock output, never from parsed names or tags.
The bounded two-way identity directory holds opaque payloads made by the same
NBT writer. Cache hits require the exact object and the original depth guard;
collisions, independently read tags, other list fields, and custom or
negotiated registries keep the normal writer. Unknown/dirty/extension handling,
Anvil placement, target data, sync ordering, and source validation do not
change. This does not port the native general binary `LoadCache` or provide
shared-world/provider authority.

## Native evidence

`stock_save_tables_fixture.calx` uses the actual pinned native `ChunkFormat`
from the stock 26.4.1 server jar. Every `StateCodec.encode`/biome payload is
checked: 37,840 block states, 4,430,254 bytes, SHA-256
`26a7b13ec5c2c4183a9855005a946f9313d49b26ba89045369b5da2d088942e0`;
68 biomes, 1,700 bytes, SHA-256
`1c404b335e7ab46b44fbba2b359f7e86f2919792eca68fd1aecbf0521e3860be`.
Actual native `ChunkData.parse_bytes` -> `write_bytes_cached` using shared
`SaveTables` equals both the one-shot direct writer and the ordinary tree
writer for all eight 24-section FULL profiles (192 sections, 786,432 block
cells plus 786,432 block-biome cells; string-only, single, compound-only,
mixed, 4/5/7/8/9-bit and signed coordinates). Native `RegionStorage.write`
then closes and reopens the physical MCA rows. Java rebuilds their sections
through the actual stock palette owner, writes its own signed MCA rows, and
compares the entire raw native payloads on cold reopen: 1,649,270 bytes.
The bundled gzip is eight length-prefixed raw native rows. The test also races
cold shared entry publication on four workers and controls foreign-identity,
custom-registry, and depth-limit fallback.

Rebuild the native fixture from `java/tools/reference/stock_save_tables_fixture.calx`
(as `src/test/stock_save_tables_fixture.calx`) using the pinned Calx compiler
`d41d6e119a66983359184bdde464281da7c4debb`; run
`reproduce-stock-save-tables.py --classpath <classes-and-resources> --native
<fixture> --jar <server-26.4.1.jar>`. The standalone Java test checks the bundled
native witness without the native compiler. The benchmark mode is separate.

## Scoped A/B

JDK 21, CPU6, 512 MiB fixed heap, three separate fresh JVM pairs (A/B, B/A,
A/B), eight warmups and five measured samples per fork. Each sample constructs
and serializes the same immutable stock RuntimePalette rows four times; includes
root construction/hash, excludes terrain generation, compression and disk IO.
Every byte hash agrees across baseline and candidate for both fixture groups.
Ordinary-width 1/4/8/16/17-entry profiles (5 columns per repetition): pooled
wall 109.309 -> 93.158 ms (10/15 wins), CPU 64.696 -> 42.096 ms (10/15),
allocated 30,760,568 -> 25,327,120 bytes (15/15, -17.66%). One fork was
unfavorable, so this is not a repeatably established ordinary-width wall gain.
Dense 127/255/257-entry controls (3 columns per repetition): wall
192.453 -> 101.314 ms (1.90x), CPU 134.742 -> 48.426 ms (2.78x), allocated
121,022,512 -> 49,632,912 bytes (-59.0%); 15/15 wins on all three metrics.
The immutable table is retained lazily, not allocated per save or worker;
these allocation measurements are warm scoped, not a retained-heap estimate.
No whole-world generation, disk throughput, Calx-vs-Java or server-tick speedup
is inferred from these comparisons.
