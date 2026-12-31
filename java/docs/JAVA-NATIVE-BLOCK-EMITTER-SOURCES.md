# Native stock block emitter sources

This ports the actual current `light_sources` source owner in
`src/world/light.calx` (source SHA-256
`8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196`),
with the section lookup and local palette mapping in `world/chunk.calx`
and `world/block_palette.calx`. The native owner skips sections without
emitters, maps the emission values for each section, and emits packed
positions in ascending section/Y/Z/X order. It recognizes a single
uniform glowing state and scans nonzero bytes of mixed sections in order.

The Java source owner uses the existing held stock palette and exact
stock light table. For a local palette it maps the named slots once to
four 64-bit masks, skips a wholly dark palette, emits all cells for a
wholly glowing palette, or fuses the mixed mapped-byte scan into the
actual packed-slot traversal. The latter also handles the controlled
Sub4 representation and ignores unused last-word slots. Old named but
unused glowing slots are conservative: only occupied slots produce
positions. Direct global IDs are looked up against the same emission
table. Unlike the native section counter, this Java adaptation stores
no additional mutable counts; it can do extra work on a stale palette
but never invents an emitter.

Existing current held-body selection, chunk-position order, custom or
rebound-property fallback, empty/missing-column behavior and the
BlockPos list boundary remain unchanged. The existing light engine
still enables the column, checks backing storage, re-reads actual
emission and enqueues in exactly the same order. No propagation,
admission, persistent or wire-format change is made here.

## Proof

Pinned native compiler `d41d6e119a66983359184bdde464281da7c4debb`.
Reproduce from the pinned tree:

```sh
java/tools/reference/reproduce-native-stock-block-emitters.sh /path/to/pinned-calx \
  > /tmp/native-stock-block-emitters.tsv.gz
```

The uncompressed native output SHA-256 is
`9fd9ef8a8a22ef1e6ef889dff45ab072dfc5fa66af7e067dd6bb3a00c1ec4ddf`.
The compressed fixture contains 39 actual stock chunk profiles across
four bounds, 117 ordered native lists and 107,506 exact packed emitter
positions. Empty/occupied dark, uniform and mixed glowing, stale
emitter removal, wide local and global cases are included through the
actual native Section/Chunk/map/light_sources path, with signed chunk
coordinates. Java compares every position against native and its
original scalar owner; additional Java controls cover every local
width, old duplicate slots, controlled Sub4 width changes, and the
custom light-table and missing-column fallback.

`StockBlockEmitterMapTest` also exercises 18 physical cold Anvil
source columns in two real held 3x3 light cohorts. Initial and edited
light packets/documents are byte-identical with the unmodified scalar
production owner: SHA-256
`9e9303b4bc23c03c37a2e1b62cfcfdc6617f131298f4857a4656982b12e61bab`.
The held seam edits expose level 15 at the source and 14 at its
neighbor before physical save/reopen; source removal also drains.
This digest is asserted on the default production path.

Focused regressions passed: FixedBlockLightTest (682,098 values and
the established digest), LightArrivalBatchTest (native packet hashes),
LightChunkReplacementTest, SavedLightingWorldTest (435,400 native
bytes), WideLightStatesTest, WideFullLightingStorageTest (custom
emission, remapped reload, no stock send), PalettePackLocalTest.

## Scoped A/B

Same JDK 21, CPU 8 affinity, fixed 256 MiB heap; 3+3 independent
fresh JVMs, ABBAAB, 80 warmup passes across the same 12 stock profiles
of 24 sections, eight measured batches of 12 passes (144 source
scans/batch). The result list escapes; every fork has the identical
ordered packed output SHA-256
`ef099be09d9cb3afe915b7498f311c27b6ebc506b51d43a3b3ff3ccbbf6cf962`.
See `evidence/native-block-emitters-java-ab.tsv` for every batch.

Median of fork medians (source enumeration only):
- elapsed: 98.707 -> 11.894 ms, 8.30x;
- thread CPU: 97.098 -> 7.369 ms, 13.18x;
- allocation: 5,007,312 -> 5,077,968 bytes/batch, +1.41% (the
  existing position objects dominate; the local visitor has a small
  additional transient cost).

All three mapped fork medians were faster than every scalar fork
median for both wall and CPU. Wall dispersion is visible in the
recorded samples. This is a Java-vs-Java source-enumeration result,
not a whole-world generation, light propagation, server tick, or
Calx-vs-Java performance claim.
