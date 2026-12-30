# stock authored enchantment rolls

The verified 26.4.1 loot reader can compile seven authored stock documents in its
detached profile: end city treasure, jungle temple, stronghold corridor, crossing
and library, trial chamber rare reward, and fishing treasure. The level function
uses the stock enchantment registry, primary/supported item sets, cost ranges,
weights, and two-way exclusions. It preserves holder order and f32 rounding.

The native witness runs Calx's actual loot table evaluator against the same
stock JAR. For 256 seeds per document, it records ordered stacks (item, count,
damage, full enchantment id/level map) and the next legacy RNG word. All 1,792
rolls agree: 6,004 stacks, including 1,147 enchanted. A separate 600-case
witness records every selected enchantment in pick order and the next RNG
word. Seven enchanted stacks survive a write and cold reopen of an actual
entity Anvil region. This is semantic stack equivalence, not a claim about
native HashMap serialization order.

This does **not** unpack a live chest, activate fishing, add a command modifier,
admit inline tables, or borrow a live world's random sequence. Pending loot in
saved containers stays pending. The ancient city and ominous trial rare reward
still need other functions and are not admitted.

The Calx source is `java/tools/native/stock_authored_enchantment_rolls.calx`.
Place it and the existing `stock_loot_empty_level.calx` fixture on the native
module path. Build with the pinned Calx compiler and pass the stock server JAR
as its sole argument to reproduce the TSV consumed by
`calcite.runtime.StockAuthoredEnchantmentRollTest`.
