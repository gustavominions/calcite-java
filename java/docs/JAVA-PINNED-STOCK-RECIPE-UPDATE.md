# Complete explicit stock UpdateRecipes packet

`PinnedStockRecipeUpdate.compose` takes the verified
[`PinnedStockRecipeProperties`](JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md)
and [`PinnedStockStonecutter`](JAVA-PINNED-STOCK-STONECUTTER.md) exports
from 26.4.1. It uses the normal Java packet serializer and checks the
entire body, including the packet ID. It can supply `update()` as the
UpdateRecipes value in `PreparedJoinPresentation.Recipes`; the owner
must still provide the actual player's book settings and initial book
entries separately. This does not configure a default or join path, open
a bundle at runtime, or bundle any Mojang packet data.

The standalone Calx witness runs the unchanged stock recipe and item
component codecs on all 2,107 original definitions in original resource
order. It binds the original item tags and trim-pattern names from the
exact local bundle, runs `Recipes.of`, and emits one complete body
through the actual `ClientboundUpdateRecipes` serializer. No server,
plugin, or JAR executable is run.

Use the same pinned checkout and build instructions as the property
reference. Run the resulting fixture with `--update`:

```sh
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar --update \
  | cut -f2 | xxd -r -p > /tmp/stock-update-recipes-native.bin
```

The body is 4,040 bytes, SHA-256
`034b7790dd1b0bcc16e37262db728fd58f442540eeae3983f2a6af8d8ea70a19`.
Run built test class `calcite.wire.PinnedStockRecipeUpdateTest` with
`registry-wire-779.bin`, `recipe-properties.tsv`, `stock-stonecutter.tsv`
and `stock-update-recipes-native.bin` as arguments for direct comparison.
