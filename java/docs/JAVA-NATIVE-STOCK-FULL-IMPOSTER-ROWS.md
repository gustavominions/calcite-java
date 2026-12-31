# Native FULL imposter container light handoff

Native `src/worldgen/generator.calx:Worker.make_terrain` calls
`RegionChunk.imposter_of` for a saved FULL neighbor. This loads the saved
block entity rows (including already written and pending rows), keeps
saved blocks/biomes and final heights, and clears the imposter's ticks,
entities, marks and saved light. An already-decorated center's remaining
light operation reads that terrain, not the neighbor's block entity fields.

Java's direct retained lighting owner previously refused a complete current
FULL neighbor carrying any block entities, including where all
225 required terrain slots and the already-decorated source were available.
The terminal-only adapter now accepts canonical typed stock chest, barrel,
dispenser and dropper rows, with the actual stored 0/1 `keepPacked` flag.
Every row must match its physical saved block and the existing retained
stock field validator, with no dynamic or unknown codec metadata. The
temporary packed validation view is never a save or activation. Only the
private light projection omits the rows. The document retains its initial
typed DataVersion in memory across detached tag/section updates, so the
historical normalizer cannot manufacture a current-only receipt from an
earlier physical schema. This provenance is never serialized and no
other decoder or normalization path consults it. The original physical bytes remain
under the unchanged full-neighborhood comparison at publication. No
neighbor is promoted, saved or written, and no feature job is dispatched.

The existing active `ordinaryStructuredFullDependency` and
`terminalLightingDependency` gates, positive structured light owner,
mutable imposter feature/BE writes, live pending activation, unknown or
custom fields, provider biomes and original-mob gates are unchanged.

## Physical witness

`java/tools/native_stock_full_imposter_rows.calx` builds actual native FULL
saves through `ChunkData.lit_for_save`, parses those exact bytes with
`ChunkData.parse_bytes`, and then calls native `RegionChunk.imposter_of`.
Four saved FULL sources at (1,0), (-1,-1), (0,1) and (4,0) contain 28
typed stock container rows: 12 already written and 16 pending. These
containers are enclosed within opaque stock terrain for the light proof.
The genuine native raw FULL documents total 40,145 bytes; the transcript
also records the native retained rows, all 393,216 block IDs, 6,144
representative quart IDs and 2,048 final height values.

Compiler: d41d6e119a66983359184bdde464281da7c4debb, pinned stock 26.4.1 jar.
Uncompressed transcript: 1,650,754 bytes; SHA-256
`76df766228b9d76e7322e3b1431da9b565a2e27d3b5b382c119a5f8097417f8c`.
Resource: `stock-full-imposter-rows-26.4.1.bin.gz`.

`InterruptedBelowZeroRetrogenTest full_imposter_rows` writes and reopens
every exact native FULL document in real Anvil files, compares the native
physical rows and terrain, and uses the stock generator's saved ticket
restart path for an already-decorated center. The prior owner admitted the
same physical block geometry with only neighbor block entity metadata
removed, and refused the actual native imposter at (4,0). The corrected
owner takes nine direct light reads with zero feature jobs or late writes;
all 224 physical neighbor saves remain byte-identical. The center's
6,244-byte FULL and 3,159-byte packet are exactly equal to the independent
metadata-free control, including a cold reopen. The active center and stale
physical source still refuse, and the private shape gate rejects unknown
row metadata, provider-owned biome data and an earlier physical DataVersion
even when its detached tag is changed to match current exactly.

This is a terminal saved neighbor source handoff. It is not an independent
native whole-center light-packet parity or mutable imposter implementation,
and carries no performance claim.
