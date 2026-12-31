# Native ordinary structure biome columns

Native `worldgen.biome_source::valid_in_column_cached` and
`all_in_column_cached` use the actual `SourceBiomes` owner's five horizontal
climate channels, bounded raw depth column, and two local root-depth leaf
proofs. `StructureWorld.valid_in_column` calls the first for ordinary structure
starts; `scattered.monument_bits` calls the second across the surrounding
columns, then checks the actual center. Java previously performed repeated
per-quart calls for both. The ordinary stock `ClimateBiomeSource.Resolver`
now takes one bounded column, using the already proved raw f32 horizontal
depth offset and original Y gradient/add/quantize order, then walks the native
leaf proof in original order. The proof resets per column, retains precisely
the leaf from the short-circuited prefix, and never chooses a different leaf
on a tie. The Java structure tag membership sets remain unchanged. Native
any/all column loops are the only new consumers; no placement, selection,
structure set, biome, bounds, terrain, or other generation authority changes.
Written/custom/negotiated, fixed, Nether, out-of-world or nonmatching graphs
and ranges keep the prior scalar path. The new path is only the already proved
pinned packed stock Overworld/Amplified/Large Biomes source in its admitted
coordinate range (-30,000,000 to 29,999,999 blocks), the ordinary world quart
vertical range -17..79, and at least two positions. No horizontal stronghold
reservoir, GPU or provider change.

## Native source witness

`stock_structure_biome_columns_fixture.calx` uses actual stock 26.4.1 registry
and density assets, native `SourceBiomes.valid_in_range/all_in_range_bits`,
and an independent per-quart native source without assuming where a cave
biome or tie lies. The 8 preset/seed combinations generate
1,024 any/all decisions (392 true, 632 false), 1,024 exact early-stop retained
leaf identities and 1,024 follow-up point/leaf pairs, including empty,
single-quart, long columns and Nether fallback. Java proves the same against
both the new owner and independent point walk, including registry and clipped
fallback controls.

The actual native `StructureState`/`create_structures` selected-set path then
runs 47 ordinary random-spread monument/shipwreck candidates (4 positive,
43 negative, native authored set membership and exact start NBT). The native
`Generator.full` produces the ordinary seed42 shipwreck at (-46,28), and its
actual `RegionStorage` writes, closes, and cold-reopens the 62,218-byte unlit
FULL source. Java's actual stock generation and lighting owner independently
materializes that same column and physically cold-reopens it. All 98,304
block IDs and 98,304 block biome IDs match the native source. The entire
structure starts/references metadata is compared; native unlit and Java lit
raw FULL bodies are not asserted byte-equal. No synthetic accepted structure
or extra live entity admission is inferred.

Native compiler `d41d6e119a66983359184bdde464281da7c4debb`, verified stock jar.
The bundled transcript is 44,000 uncompressed bytes, SHA-256
`a7263c57cb06004580cc42a87f97c93e4ad031f8dcfc15a70f8bd4deeb15f785`;
raw native FULL receipt SHA-256
`0072a56da6e355e7567a2674ac57b61b0af8f9b2fd9a463cea49cb9a46fd1131`.
The standalone Java test checks the bundled columns and selected actual starts
with `CALCITE_TEST_PLAY_ASSETS`; pass `full` for the complete physical owner.
Reproduce from `src/test/stock_structure_biome_columns_fixture.calx` (copy the
reference module there) with the pinned Calx compiler, then run
`reproduce-stock-structure-biome-columns.py --classpath <classes-and-resources>
--native <fixture> --assets <stock-assets-folder>`.

## Scoped A/B

Three fresh JDK21 processes, CPU7, 650 MiB fixed heap. Four warmups and five
alternating scalar/column pairs per fork, 1,024 stock columns per sample,
including any/all short-circuit, full column and exact retained leaf hashes.
The result+leaf hash `dd8c702a28d98ee4` agrees in all 15 pairs. Pooled median
wall 56.721 -> 54.890 ms (8/15 wins), CPU 30.630 -> 27.592 ms (9/15),
allocated 2,717,936 -> 2,195,640 bytes (15/15, -19.2%). One fork lost on
elapsed/CPU; elapsed under concurrent machine load is inconclusive. No
repeatably-established time gain, Java-vs-Calx, full terrain throughput or
server-tick speedup is claimed. This is the omitted native whole column
eligibility owner and its bounded scratch allocation reduction.
