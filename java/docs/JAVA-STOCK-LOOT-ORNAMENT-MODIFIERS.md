# Detached stock ornament loot modifiers

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/loot.calx::modify_stack_or_throw`, the source
`set_instrument`, `set_enchantments`, `Stack.transmuted` and
`Stack.set`.

The verified stock jar contains one regular horn modifier
(`chests/pillager_outpost`) and eleven authored literal enchantment
modifiers. The pure owner is deliberately not connected to a live
table, menu, equipment load, item grant or supplied NBT decoder.

The horn's verified `#minecraft:regular_goat_horns` holder sequence
comes from the pristine synchronized registry tag in its actual
order, not alphabetical or numeric registry order. Exactly one RNG
draw chooses a member. Replacing the component cancels a removal and
omits the default ponder instrument from the patch.

The literal enchantment modifier overwrites its authored levels
(0 removes, level clamped 0..255), preserves unrelated enchantments,
and does not refilter the native authored multi-protection sets.
Its existing detached book result becomes an enchanted book using the
native transmute patch semantics. Its selected stored/ordinary
enchantment component must exist; an explicit removal stays removed.
This is one immutable data value, not book cloning, repair, or an
inventory operation. Dynamic providers, `add`, contextual conditions,
unknown names, external tags, and non-pristine registry are refused.

The other already-supported detached trial potion rolls were left
unchanged: they already produce the same typed value. The broader
loot evaluator also controls live/command table eligibility and was
not widened.

`StockLootOrnamentModifiersTest` independently reads all authentic
modifier occurrences from the verified jar. The existing generic
native fixture `stock_loot_value_modifiers_fixture.calx` checks each
modifier against the actual native source table and runs the real
modifier with an EmptyLevel rejecting any world access.

With assertions enabled: 12 actual authored occurrences, 225 exact
complete structural NBT comparisons and raw RNG checks (26,012 native
bytes), all four regular horns, 45 default horn elisions, three book
transmutations, eleven retained enchantment removals, and seventeen
multienchantment rows. Prior unrelated components, overwrite
semantics and old values were included. Four unsupported-input
controls and the empty-input no-draw control also pass. No live
server, item admission or raw compound key-order claim.

## Reproduce

Reuse the pinned native generic fixture and build documented in
`JAVA-STOCK-LOOT-VALUE-MODIFIERS.md`, then run:

```sh
/tmp/stock-loot-values /path/to/server-26.4.1.jar /path/to/stock-loot-ornaments-input.tsv > stock-loot-ornaments-source.tsv
```

Input SHA-256:
`173486fc97c9773c8a6d3e0b7dd92997cf3b384b55dc8a3daa61d9370b1bfd70`.
Output SHA-256:
`c41a9dac94de421d8f5165d62e24fa0929557fa0b24094091b5ceeb534fdf029`.
Pristine registry export SHA-256:
`23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1`.

Run `calcite.runtime.StockLootOrnamentModifiersTest` with assertions
and `CALCITE_TEST_PLAY_ASSETS` pointing to the official server jar
and verified registry export.
