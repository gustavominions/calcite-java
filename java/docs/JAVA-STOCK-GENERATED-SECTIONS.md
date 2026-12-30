# Native generated stock section materialization

Native `worldgen/generator.calx::to_chunk_view` uses
`pack_section_4bit_u16`, `pack_section_wide` and
`Section.from_counted_container` to materialize ordinary narrow Filled
rows. Java's generated stock handoff previously built a boxed intermediate
`PackedPalette`, inserted an unused AIR palette slot for every mixed section,
repacked/unpacked, and recounted the decoded palette. The actual native
generator starts its compact palette with the first cell, **not** AIR.
This differs from the generic historical air-seeded `chunk` mutation probe
and the separate native `FlatWorld.layered_lit` fast owner.

The existing verified stock `TerrainHandoff` now executes a local touched-ID
LUT packer: uniform sections, 16-block uniform row nibble words, exact
first-appearance 4-bit palettes, native 17..255-state 5..8-bit no-straddle
words, and the existing general palette fallback at a new 256th ID. Counts
are accumulated with palette IDs and installed with the actual generated
section. The native `Chunk.prime_finals_flat` owner reads the same immutable
raw rows, skips empty sections and primes the four final heights in one
active-column Y-outer traversal; input generation maps and marks remain
unchanged. No live state storage, external registration, extra chunk reads
or palette sharing. The pre-existing non-stock/wide registry handoff and
ordinary `restoreSection`/`primeHeightmaps` remain their original owners;
`UniformFlatGround`'s actual layered_lit path is unchanged.

`java/tools/extract-stock-generated-section-source.py` verifies the pinned
native generator source SHA-256
`0daebc74525b71ae7d4388ec07633a52607d7d97ad6f9115464ac81ccc20164a`
and extracts the original pack functions (only `to_chunk_view` visibility
changes to make the witness callable; algorithm bodies are unmodified).
Compile `native_stock_generated_sections.calx` with that generated module
against Calx source 0a957126. It consumes the raw stock retained rows emitted
by `NativeStockGeneratedSectionsTest --emit PATH`. Input SHA-256
`05346e69866e7539447af104c2f7720a99b5b2faeb5fdae9467ff9e6b2795da5`.
The bundled expected native output expands from 18,421 compressed bytes to
288086 bytes; raw SHA-256
`7ead73bff1ee21acc3b38dda413defc3802e9c37f7dcbeadb6a0ea352c909b5a`.
Run `calcite.world.NativeStockGeneratedSectionsTest` with the verified
`CALCITE_TEST_SURFACE_ASSETS` projection. Four actual stock SurfaceTerrain
presets plus 8/16/17/255/256/257-state, cave/void air, fluid, vegetation,
partial and uniform sections: nine native columns, 98 sections, 401,408
cells, 92,869 ordinary section wire and 95,589 aligned packet bytes;
exact stock counts, packed disk palettes, four final heightmaps and seven
physical cold MCA reopens. Baseline has eight wrong generator wire profiles;
candidate has zero. The old TerrainHandoffTest's forced unused-AIR golden
is replaced by the exact native generator proof for that same cut.
WideFlatHandoffTest's six native wide registry hashes remain unchanged.
UniformFlatGroundTest verifies all six FULL/cold cases, 51,134 exact NBT
bytes and the independent layered_lit source bytes: four native distinct
layered_lit vs direct generator wire representations, never conflating the
two owners. No playability claim follows from the detached column proof.

Scoped Java-only A/B, JDK21 CPU6, three fresh forks, four warmups and five
measured pairs each. Actual `TerrainHandoff.assemble` consumes the same
already-generated stock terrain and real nine-column quart neighborhoods:
16 actual stock Overworld/Amplified/Nether/End column handoffs per sample,
pooled elapsed 87.661→26.769 ms, CPU41.166→13.643 ms; 15/15 paired wins both,
median paired 2.931× elapsed / 3.017× CPU. Sixteen dense/special retained
control handoffs: elapsed37.901→16.097 ms, CPU16.008→8.129 ms, 13/15 wins
both, paired1.959×/1.783×. Full default `FreshWorldTerrain.assemble` on
three actual new Overworld columns per sample was mixed: pooled
463.303→467.697 ms, CPU224.177→226.081 ms, 8/15 wall and 9/15 CPU wins;
paired 1.035×/1.033×. All A/B logical state, biome, counts, heightmaps, marks
and persisted palette hashes match (old live wire differs from the actual
native generator by design). No repeatable complete-generation speedup,
Calx-vs-Java throughput or serverwide performance claim.
