# Bounded stock player distance prefix

Native `server/network.calx::by_distance` and the existing
`command/selector.calx` parser at Calcite
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, in the already admitted stock
player-only selector owner.

The native strict distance insertion sort keeps the incoming ordinal on
ties. In the detached robustness case, a NaN compares neither less nor
greater and bars every subsequent key from crossing it. The entire
requested prefix therefore consists of ordered runs separated by those
barriers.

For larger admitted rosters and explicit nearest/furthest limits from 2 to
64 (less than half of candidates), retain only the required prefix in a
primitive-key max-heap of the worst retained row. Compare the native squared
distance and original matching ordinal, not an unstable heap tie. At each
NaN, flush just the retained run in stable order, append the barrier if
there is still room, then continue with the remaining prefix capacity.
Keep visits to *all* candidates and existing filter callbacks when sorted,
even if the requested prefix is already full. The previous single-extreme
path, arbitrary/random order, and broad/small full sorts remain unchanged.
Memory stays bounded by the requested limit, not the size of the cohort.
No extra selector options, entity kinds, permission, connection, ticket
or roster admission authority.

## Verification

`stock_selector_distance_prefix_fixture.calx` uses the original public
native selector parser and the **verbatim** private by_distance insertion
sort/output tail on an explicit player-only input directory.
SHA-256 of that extracted native sort tail (with native indentation):
`3377b8bafcbf7b198a39f9f2e89ba73e23c67e690bdc4c2ef0e1a9ebe30e794b`.
It is an actual compiled native source routine witness, not a full native
network/server session. Compiler d41d6e119a66, output
`stock-selector-distance-prefix-native.tsv` SHA-256
`be0c3c253858377772bb2b601791af62463f20038ecc5f00ababc17c38c4604d`.

400 ordered reference digests over 512-player cohorts: five patterns
(finite distances, separated/consecutive/leading NaN barriers, infinities/
overflow/signed zero, all equal ties), native global join or local entry
order, with/without existing filter, nearest/furthest and ten limits.
33,270 native ordered output rows. Both actual direct and redirected
stock selector calls match; every sorted filter visit is checked, including
when a barrier fills the prefix. Nonfinite positions are detached robustness
inputs, not live player admission.

Three finite native-selected actual scoreboard commands with 512 candidates,
limits 7, 64, 2. Six byte-exact durable journal batches and cold physical
target row order verified, op1 refusal leaves saved bytes unchanged.
Five existing regressions passed: 120 source-transcribed scans (4,848 rows),
1,443 sparse bounded selector cuts (2,067 rows), 430 actual execute branch
dispatches, 29 native join/entry rows with 57 journal batches, command parser,
signed-message selectors, and 99 native suggestions.

## Scoped performance

`StockSelectorDistancePrefixTest --bench`: actual stock redirected
`Cut.select` across 2,048 synthetic already-admitted finite players,
different command source positions, nearest/furthest limits 2/7/17/32/64,
global and local orders. This is a large *player selector* workload, not a
claim of a server with that many live authenticated peers.
JDK21.0.13.1, CPU6, -Xmx768m, -XX:ActiveProcessorCount=1. A/B/B/A/A/B,
three fresh JVMs per variant, 3,000 warmup selections and five rounds of
1,500 measured selections/fork. Pooled medians of all fifteen rounds:

| Per actual selection | full keyed sort | bounded prefix |
| --- | ---: | ---: |
| elapsed | 443.285 µs | 61.179 µs |
| thread CPU | 390.270 µs | 47.823 µs |
| process CPU | 406.667 µs | 60.000 µs |
| allocated bytes | 84,545.595 | 1,043.200 |

8.16× scoped thread CPU speedup; 98.77% fewer allocated bytes.
All five ordered result digests and warmup digest identical across the
six forks. Two candidate rounds had higher transient allocation/time;
included in the published medians. No whole-server TPS or native elapsed
performance claim.
