# native typed stock advancement item predicates

Calx `0a957126`, `registry/predicates.calx::item` and
`world/loot.calx::item_holds/item_matches`: advancements retain a
typed item holder set and count bounds. Java's verified ordinary
advancement catalog previously reinterpreted the raw condition map,
count range and item/tag names on every inventory, consume or
location-equipment predicate check.

The verified stock catalog now owns immutable condition trees and
identity-indexed lazy plans for the already-supported source item
predicates in those event lanes. The plan captures the existing count
bounds and stock numeric holder membership (single identity or private
bit words), avoiding repeated JSON field/range and name resolution.
It is built once on first use of that exact source object and shared
by the catalog's existing readers. No mutable caller-owned or
synthetic map is cached: those retain the previous evaluator.
Unsupported fields still fail; absent items/counts, list/name/tag
normalization and all original count fallback semantics remain intact.
The inventory candidate prefilter, listener ordering, grant, reward,
persistence and location gates are unchanged. Item tag membership
comes from the same previously verified immutable bound packet.

The native witness extracts only already-admitted simple item
predicates from actual stock advancement files (inventory_changed,
consume_item, location feet); no authored or arbitrary new criterion
is admitted. Native decodes the source with the real ItemPredicate
codec and calls its advancement `Loot.item_holds` on 24 existing
stock item identities at counts 1, 2, 16 and 64. All 2,011 predicates,
193,056 checks and typed native outcome SHA-256
`8d8d66911e2ccae3ef03e72e99f25a8045c3ea628226e60b139ba2f6a1515326`
agree with Java.

Java additionally compares all 612 distinct supported raw plans over
every stock numeric item ID and edge count/out-of-range stack cases,
1,035,504 checks against the original uncached evaluator. Unsupported
stock fields and a foreign mutable predicate remain on the existing
behavior; the verified source condition maps cannot be mutated.
Existing listener/order, location equipment/structure/biome, saved
claims, advancement output and fall advancement tests pass.

## scoped runtime A/B

Original Java source `4bdafd1`, exact StockAdvancementCatalog source
SHA-256 `dd6df6a717959b1c74c2146fbc78131a28ed39d8520f02d499ceb755f1d94345`;
both use the same already acquired authentic boot archive and bound
registry. JDK 21.0.13.1, CPU affinity 7, SerialGC, fixed 450MiB heap,
ActiveProcessorCount=1, three fresh forks each A/B/B/A/A/B.
Cold catalog load is timed separately. Seven warmup and seven timed
sweeps for the 193,056 actual stock item-predicate checks and 384
inventory condition events (existing candidate lookup and full
predicate evaluation; no grant/write side effects). The two repeated
query checksums remain `5f7cfcd58ebef626` and `480d37dda3233395`
in all forks.

| fresh fork | old catalog ms | new catalog ms | old predicate ms | new predicate ms | old inventory ms | new inventory ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1481.198 | 1345.576 | 16.123 | 10.918 | 11.435 | 8.129 |
| 2 | 1523.013 | 1114.943 | 105.195 | 15.399 | 26.033 | 13.435 |
| 3 | 1645.290 | 1658.351 | 70.485 | 22.851 | 17.723 | 15.412 |
| median | 1523.013 | 1345.576 | 70.485 | 15.399 | 17.723 | 13.435 |

Median changes in this scope: cold catalog -11.65%; direct item
predicate 4.577x (-78.15% time); actual inventory condition predicate
event batch 1.319x (-24.19% time). Shared machine timings were noisy
and fork ranges overlap; these are not a whole-server, worldgen,
tick-loop or official playability benchmark.

Run `StockAdvancementItemPlanTest --bench` against both compiled
versions, with the same JVM flags. With no arguments the test runs
the actual native outcome and exact old-path checks.

Native reproduction (explicit local pinned archive):

    python3 java/tools/reference/stock_advancement_item_plan_inputs.py "$stock_jar" > "$inputs"
    cp java/tools/reference/stock_advancement_item_plan_fixture.calx "$calx_checkout/src/"
    (cd "$calx_checkout" && "$calx" build --release src/stock_advancement_item_plan_fixture.calx -o "$fixture")
    "$fixture" "$stock_jar" "$inputs" > "$result"
    cmp "$result" java/src/test/resources/calcite/runtime/stock-advancement-item-plan-native.tsv

No new criterion, component, registry identity, grant, permission,
execution authority or client admission is introduced.
