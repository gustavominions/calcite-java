# Native stock FlatPred

The independent stock predicate program ports the twelve opcodes, postorder
node/operand columns, child-index table, fixed registry block-set words
(including native empty/single-word metadata), encoded anchors and fluid
flags from `compile_pred_rec` in `src/worldgen/predicates.calx`. The program
evaluates Calx's short-circuit order, X/Z/Y volume traversal, non-priming
heightmap read, and tri-state result from `pred_eval_leaf/pred_eval_rec` in
`src/worldgen/features_fast.calx`. A -1 is distinct from false: the entire
predicate or vertical scan resumes the existing scalar owner, rather than
silently accepting or rejecting a position. The two compiled target/allowed
roots run the native vertical scan order, including the final target read.

The existing stock reader validates the predicate first. Unsupported
predicate types (including biome, sturdy and survival predicates), or a
compound with an unsupported child, remain scalar. No selected/custom
predicate is compiled. The program is consumed by filters and scans in the
previously published **explicit detached stock placement-plan lane**; the
ordinary scalar dispatch is unchanged. The raw read gate requires the
original feature facts, same stock numeric registry, a fresh held nine-column
region, at most 64 sections, and no shared read-only, retained below-zero,
imposter, wide, or live-tree owner. No terrain/registry/storage authority or
new feature admission is introduced. Generic fallback still uses the
existing modifier callbacks; the separate native combined descriptor,
air-skip specialization, or other raw pointer paths are not asserted here.

## Independent source evidence

`java/tools/reference/stock_flat_predicate_program.calx` loads each source
by actual kind/name/member path from the pinned 26.4.1 JAR; the Java side
reads that same authored member from the independently authenticated stock
facts export. Sources cover distinct predicates found in official
placed_feature (40), configured feature (29), and block_state_provider
(2) definitions. The 31 explicit controls include full/empty/single-word
block sets, all/any/not nesting, volumes, absolute/relative anchors,
unprimed heightmaps, source/flowing and invalid property ranges, and
unsupported-child refusal.

The pinned Calx release compiler `d41d6e119a66983359184bdde464281da7c4debb`
prints 2,774 rows to `native-stock-flat-predicate-program.tsv`,
SHA-256 `98263d245610cfc21652886e8fd5651654636173738bdf97b37ddbfa136b2846`.
`StockFlatPredicateProgramTest` matches:

- 71 distinct actual official predicate roots and 31 explicit controls;
- 83 compiled programs, 19 scalar-only;
- all 155 native postorder node/operand rows and 1,512 block-set words;
- all 2,158 native tri-state and resolved scalar decisions, including
  151 native -1 fallback decisions;
- all 12 opcode kinds, and five default/foreign/shared/retained/imposter
  owner refusal controls.

The flat predicate region uses actual stock blocks and state properties,
including source/flowing water, waterlogged slab, lava, cave/void air,
empty sections, mixed solid/leaves and signed neighboring columns. Native
and Java both verify the exact initialized ground/height semantics.

## Execution of the stock owner

The following previously sealed native/physical witnesses passed with the
new predicate program in the actual explicit stock placement path:

- `StockFlatPlacementPlanTest`: all 299 official placement opcode arrays,
  30 native fast/mixed executions (27 positive), 765 edits, 4,423,680
  states, 30 RNG sentinels and nine cold FULL columns.
- `StockLayerPlacementTest --native-plan`: 12 actual registered Nether
  vegetation runs, 3,323 edits, native 53,312-byte exact transcript
  (including the high-region scalar fallback).
- `StockNamedProviderCatalogTest native-plan`: the same stock pine-taiga
  seed 5 and flower-forest seed 12 biome/jigsaw paths, 35,276/29,882 bytes
  raw FULL preserved and nine-column SHA-256
  `70f410ae40b70b6c6dd0bf6ddb40ac1a8f3f44b9d0b02024fce42df98f62220e`/
  `411e45e355317a04cdab71406220c14463c346b836a68dec0426077a1ef8eda3`,
  byte exact against ordinary scalar execution in the same JVM.
- `CustomFeatureHookTest`: the existing selected/custom scope, fault,
  lease and refusal behavior remains unchanged.

No timing benchmark was run for this isolated IR owner, and it is not a
default-performance, total-reference, or whole-server playability claim.
