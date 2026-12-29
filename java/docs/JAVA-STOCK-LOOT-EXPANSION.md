# Native loot expansion and selection

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/loot.calx` (`pool_items`, `expand`, `create`).

Native entry expansion writes candidates to an output sink independently of
the boolean indicating whether a composite succeeded. In particular, a
failed sequence under alternatives can already have expanded its first
leaves: the alternatives continue, but the partial candidates remain
eligible, even if all alternatives eventually fail. The Java implementation
previously discarded failed alternatives' partial expansions. This changed
both the result and the RNG continuation of an already admitted inline loot
command.

The compiler now builds immutable leaf candidates and composes the existing
entry modifier wrappers once, inner before outer, rather than constructing
an `Expansion`, streamed candidates, and fresh wrapper closures per roll.
Each roll visits all native-ordered conditions, appending positive candidates
to a local sink. Retain a single positive candidate without a list or weight
draw; allocate/reuse the weighted list only from the second positive
candidate. Sum the weights with the same checked arithmetic after expansion,
then draw once where there are multiple positive candidates. Alternatives,
sequences, groups (including one-child group result), zero-weight entries,
condition order and modifier order follow the native composition. Immutable
tag leaves are captured during compile; ordinary condition chains use
short-circuit loops. The sampled immutable result stack is reused for the
single-item split.

No new loot entry/context/provider, permissions, pack authority, plugin or
ABI. Existing named table modifier restrictions and nested table context
remain unchanged; this is not a general custom loot registry.

## Native and physical evidence

`stock_loot_expansion_fixture.calx` uses the pinned actual `LootCodecs.read`
and `roll_given`, not a rewritten selector. The detached
`stock_loot_empty_level.calx` supplies the one actual vanilla feature flag
and panics on unexpected world calls. It contains no loot logic; its required
interface methods are from the pinned native source. This avoids pulling
`server.level`'s unrelated newer SQLite API into the pinned d41d6e119a66
compiler fixture. The command input cases need no live world data.

Nine built-in/previously admitted compositional command documents × sixteen
native LegacyRandom seeds, 144/144 exact ordered item/count outputs and
post-roll random continuation words. Native table
`stock-loot-expansion-native.tsv`, SHA-256
`0e2cbbb2c4bf593544392ef92de0e5c997ac2341b42f6ba4b7953b1d5b376d21`.
Baseline seed 0 partial-alternative returns diamond ×4 and next word
-1557280266; native and candidate return diamond, diamond, stone, stone and
-1728529858.

Five existing owner regressions passed:
`StockBlockLootContextTest` (384 native output/RNG cases),
`StockBlockLootModifiersTest` (112 native cases and all 1,311 stock block
types supported), `StockNamedLootSequenceTest` (32 native draws and saved RNG
continuation), `StockInlineLootCommandTest` (actual inventory packets and
existing permission/recipient/refusal checks), `StockLootBlockOwnerTest`
(real held FULL/Anvil-backed destination, added native all-alternatives-fail
partial candidate case via op2 /loot replace block, chest slot25 physically
stone after cold reopen, existing op1 denial unchanged).

## Scoped performance

`StockLootExpansionTest --bench`: 24 actual stock block/tool workloads
(stone, gravel, ores, leaves, crops, grass, and others; normal, fortune, silk
and shears), existing `StockBlockLoot.drops` owner and equal RNG seeds.
JDK21.0.13.1, CPU6, -Xmx768m, -XX:ActiveProcessorCount=1. A/B/B/A/A/B,
three fresh JVMs per implementation, 384,000 warmup rolls/fork; five rounds
of 144,000 rolls (720,000 measured/fork). Median of 15 rounds each:

| Per stock block roll | previous | compiled |
| --- | ---: | ---: |
| elapsed | 0.5709 µs | 0.3713 µs |
| thread CPU | 0.5409 µs | 0.3509 µs |
| allocated bytes | 1,128.212 | 767.709 |

1.54× scoped thread CPU speedup, 31.95% fewer allocated bytes.
Identical five result/order/RNG continuation digests and identical warmup
digest across all six forks. This is an actual stock loot roll benchmark,
not whole-server TPS or a Java vs Calx terrain comparison.
