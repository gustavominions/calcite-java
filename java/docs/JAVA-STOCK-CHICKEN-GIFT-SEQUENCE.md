# Ordinary saved chicken first gift sequence

Native `server.network.shown_laid` calls `made_sequence` and rolls the authored `gameplay/chicken_lay` GIFT table. The pinned 26.4.1 table (SHA-256 `cca968bac025ed5b264a2a4bfd597f76e4ad9c353c83b4bdeeb9605dcddbea61`) has a constant single roll and exactly one eligible alternative for each known temperate/warm/cold variant. Native `world.loot.pool_items` constructs that one selected stack without a weighted-choice draw. The named sequence is created if absent, but its generator words and dirty mark do not advance; `RandomSequences.lend/give_back` and the normal saved-data checkpoint own that boundary.

The Java stock loot owner verifies the entire table, including all predicates, items, constant roll and named sequence. It binds only through the existing ordinary vanilla non-replay world selection. A data receipt is taken only on the first exact canonical saved NoAI/NoGravity ordinary chicken timer due turn, with the existing continuous idle constructor witness, original positive saved timer and current active tick count, ordinary known variant, untouched still dry held shell, no actor/opaque/unsupported state. Still-current canonical body, position, availability, held resident, authenticated loot and native constructor-source authority are checked again at the existing lay call. The same item creation, old sound, body RNG and timer path remain unchanged; production private saved ambient still retires on the due turn. No broader actor, new drop/constructor, travel, sound, game-event receiver, plugin, registry, custom table or user authority is inferred.

## Evidence

The native fixture uses actual registry loaders on the authorized local stock server JAR and calls real `Loot.roll_table`, `random_sequence`, `RandomSequences.lend/give_back/pack/load` with the exact GIFT context. Across three world seeds, two salts, both include flags and fresh/clean/previously drawn states: **216 chosen gifts and 72 cold sequence rows**, zero RNG draws for every gift. Raw packed native sequence NBT SHA and both generator words match on every row in `StockChickenGiftOwnerTest`. Reference SHA-256 `9799074fbe1ecc06cf73ce24a6a7b5ec4589a5e5c63a02ebe49dea2d5f6be487`.

The real Java tests also execute six existing explicitly seeded canonical due turns, compare native retained chicken and egg body RNG, native egg UUID/motion/yaw, saved lay timer/pickup delay, and physical entity Anvil cold reopen. Three actual production-constructor-reservation routes (one of each stock variant) run with/without the new binding: body/item saves, sound receipts and old ambient retirement are identical. The named saved-data owner agrees with the native seed words. A fresh dirty bank checkpoints the zero-draw name physically and cold-reopens it. A clean bank retains the newly made name in memory with no dirty mark, the unchanged file persists until another actual draw dirties the bank, then the ordinary checkpoint and cold reopen retain both names. This preserves the native dirty semantics rather than forcing an extra save. Production's existing egg constructor/sound fallback is not claimed native exact; only the authored gift/sequence data owner is closed.

Reproduce with pinned compiler d41d6e11 and the authorized local server JAR:

```sh
python3 java/tools/reference/reproduce_stock_chicken_gift.py . /tmp/stock-chicken-gift.calx
/path/to/pinned-calx run --stdin src/test/stock_chicken_gift.calx -- /path/to/server-26.4.1.jar < /tmp/stock-chicken-gift.calx > /tmp/chicken-gift.tsv
sha256sum /tmp/chicken-gift.tsv
```

Run `StockChickenGiftOwnerTest` with `CALCITE_TEST_SERVER_JAR` and `CALCITE_TEST_REGISTRY_SNAPSHOT` pointing to the existing verified stock assets. Existing `ResidentEggAmbientTest` remains unchanged.
