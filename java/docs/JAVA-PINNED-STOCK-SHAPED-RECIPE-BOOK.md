# Pinned stock shaped recipe book

The unchanged stock reference builds all 2,107 recipes in the pinned
26.4.1 bundle's original registry order. `--catalog` writes each stable
recipe key, its serializer kind, and an original recipe-book packet
with its displays and notification bit. The global display IDs are
contiguous before filtering; groups follow the original first-seen
allocation. There are 1,798 displays and 113 represented groups.

| Display wire kind | Original | Java typed |
| --- | ---: | ---: |
| Shaped | 849 | 849 |
| Shapeless | 421 | 421 |
| Furnace | 116 | 116 |
| Stonecutter | 382 | 382 |
| Smithing | 30 | 30 |
| Total | 1,798 | 1,798 |

The typed codec covers the six dye displays (six `dyed` and
twelve `only_with_component` slots) and the imbue display (two
`with_any_potion` slots). These are descriptors, not gameplay
effects, and none of the seven is added to the shaped-only export.
All 30 smithing displays are wire-typable: 12 stock transforms and
18 trims. A trim uses two child slots and a synchronized pattern
holder, encoded as its registry ID plus one; inline patterns are not
part of this subset. The codec does not apply smithing effects.
The 17 suspicious-stew displays use exactly one added effect-list
component, no removals, and an ordered list of mob-effect IDs with
signed VarInt durations. Only this patch on the stock stew item is
supported; it never applies an effect. All 40 transmutation displays
are also wire-typable, including composites. The report lists all
source families and recursive slot occurrences.

This is full wire coverage of the pinned display census, not a
complete game catalog producer or a player-book default. The
aggregate packet is a reference witness, not a player state. An
explicit full producer still needs the 316 zero-display recipe keys
and their original special-recipe semantics in addition to the
display rows; a learned player needs a registry-aware bridge from the
typed replacing book to prepared join inputs.

The largest complete family is the 848 ordinary `crafting_shaped`
recipes, all with unpatched results. The imbue recipe uses the same
outer display kind but is a different serializer and is not included.
`PinnedStockShapedRecipeBook` requires the exact local shaped export,
decodes and re-encodes every row with the typed Java codec, and preserves
the original IDs, group numbers and notification settings. The
caller receives only this family; unrelated keys still refuse a saved
book rather than disappearing. No data is bundled or installed in the
server.

Build the small reference as in
[JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md](JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md):

```sh
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar --catalog > /tmp/stock-recipe-book.tsv
python3 java/tools/audit-stock-recipe-book.py /tmp/stock-recipe-book.tsv --shaped /tmp/stock-shaped-book.tsv
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar --catalog-packet \
  | python3 -c 'import sys; sys.stdout.buffer.write(bytes.fromhex(sys.stdin.read().split("\t", 1)[1]))' \
  > /tmp/stock-recipe-book-native.bin
```

Full native export SHA-256:
`c7d8eae60e69ff0664644d5bdfbaa271f1ce8839264ffbdfb1c46d6011f59bd0`.
Shaped export SHA-256:
`78a864ab45df22f239dac13590aa8b1dac0ee274fb373a412390ce4d98cef890`.
Aggregate native body: 100,395 bytes, SHA-256
`3a6bb4aa359845f8c53717cbd8e1c03fb4cb7d1a3f8d9fb2a9c9acf60952ab03`.
Run `calcite.wire.PinnedStockShapedRecipeBookTest` with the shaped
export, full native export, authenticated `registry-wire-779.bin`
and aggregate native body. The test compares all typed bodies,
independently checks all 18 trim pattern holders, and directly
compares the combined body against the original.
