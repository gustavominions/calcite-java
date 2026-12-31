# Stock configured and placed feature catalog

The Java stock owners now share the named configured and placed holder graphs
in one generation context, following `Catalog.read_feature`,
`Catalog.read_placed`, `Catalog.read_placed_direct` and the two ID tables in
`src/worldgen/features.calx`. The preceding named state-provider table is
unchanged.

A named read returns the completed holder for the canonical ID; identical
inline objects get independent entries. Configured builders may be shared
by different placement chains. Child entries are appended before their
parent, and pale-moss tree decorators read the configured patch directly
rather than inserting a synthetic placed entry. Local schedule dispatch
continues using its already-resolved keys. The current registered key and
biome check remain at the callsite; a nested or feature-pool use does not
inherit a top-level biome key. Every cached holder carries its maximum
relative decode depth, so sharing cannot evade the existing nesting bound.
Insertion occurs only after successful construction.

The catalog belongs to the exact feature-facts identity and generation
bounds. Concrete structure-template sources share plans only within the
same source; changing that source creates a distinct plan table, while
the context-only named state providers can still be shared. Lazy template
sources are not opened to determine identity. No global table, runtime
world/RNG capture, selected/custom hook expansion, or new feature admission
is introduced.

## Native witness

`java/tools/reference/stock_feature_catalog_graph.calx` reads the actual full
26.4.1 authored registries under Calx's own readers (release compiler
`d41d6e119a66983359184bdde464281da7c4debb`). The 561-row checked-in transcript
`native-stock-feature-catalog-graph.tsv` has SHA-256
`27c5322e83944d46f60b5323e7d257419bf708a316080da9f2aedecf112b3be3`.
All 299 named placed roots and 261 named configured roots, including all
six configured coral subpath names, are read. Native qualified/unqualified
aliases return the same named holder, distinct direct placed objects share
named configured holders, native named generating keys are checked, and
equal direct configured literals remain distinct.

`StockFeatureCatalogGraphTest` compares every postorder placed/configured
index and table size against the native transcript (979 placed entries,
380 configured entries after the last direct controls). It also checks the
two named table sizes, missing holders, differing bounds/template owners,
canonical aliases, and 51 cached/fresh maximum-depth controls (48 accepted).
These counts describe decoded feature ownership, not worldgen output or
whole-server parity coverage.

## Physical execution and preparation cost

`StockNamedProviderCatalogTest` exercises the actual ordinary stock
decorator and feature-pool jigsaw path, checks that the concrete matching
context reuses named placed/configured plans, then composes FULL sections
and performs cold Anvil reopen. Before and after the feature graph change,
the same-JVM comparison produced byte-identical complete nine-column frames
and physical FULL payloads:

| Biome / seed | FULL bytes | FULL SHA-256 | nine-column SHA-256 |
|---|---:|---|---|
| old_growth_pine_taiga / 5 | 35,276 | `7f03e0b813e680eca36137016e434f866c43a7362e934a32f44c0bd4dd2a64b7` | `70f410ae40b70b6c6dd0bf6ddb40ac1a8f3f44b9d0b02024fce42df98f62220e` |
| flower_forest / 12 | 29,882 | `2d22774502cc254dbf53462ce5bffafde844ae59133bf846afc3172d465d3437` | `411e45e355317a04cdab71406220c14463c346b836a68dec0426077a1ef8eda3` |

Ten additional focused tests passed: CustomFeatureHook, DeclaredFeatureOwner,
DeclaredFeaturePredicate, DeclaredFeatureStatePredicate, FeatureProviderFallback,
ForestDecoration, NativeFlatFeatureContext, StockFeatureGroundColumn,
StockMeadowDualNoise, StockTemplateFeatureOrder.

`java/tools/bench-feature-catalog/Prepare.java` measures preparation of all
299 actual named placed roots, eight catalog lifetimes per measured batch,
three warmup batches, six independent JVMs in A/B/B/A/A/B order, CPU 7 and
one active processor. Before already had the named-provider table. Median
thread allocation falls from 513,900,328 to 263,105,664 bytes (-48.80%);
median wall 481.106 to 363.751 ms and thread CPU 172.629 to 140.587 ms.
Three pairs favored the graph; one large old-wall outlier also indicates
noisy shared-VM timing. These are Java-vs-Java catalogue preparation measurements only,
not an asserted terrain-generation or tick-rate speedup against Calx.
