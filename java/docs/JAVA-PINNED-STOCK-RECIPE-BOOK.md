# Pinned stock recipe book provider

`PinnedStockRecipeBook.load` accepts only the authenticated local
26.4.1 `--catalog` export. It retains all 2,107 original recipe keys
in registry order and the 1,798 typed displays in their original
global order. The combined display body must match the native
receipt, including groups, placements and notification flags.

The 316 zero-display recipes are not missing rows. The pinned
`world/recipes.calx` classifies brewing, decorated pot and
`crafting_special_*` serializers as special. Its saved-book loader
resolves known and highlighted IDs independently even for those
keys, while its initial packet writes no displays for them. Only the
verified complete catalog enables that behavior on the strict Java
save path. An ordinary caller-supplied or partial catalog still
cannot treat an empty descriptor as a known saved special. Missing
or malformed book fields and unresolved names refuse the whole
snapshot rather than producing a partial replacement.

The two local native saved witnesses cover an explicitly saved
special-only book (legitimately zero displayed entries), and a mixed
book with ordinary, special, transmutation, stew and trim entries.
The mixed witness includes eight displays for one recipe,
highlighting independent of learned keys, and first-seen saved
order. Both original `recipe_book_settings` and replacing
`recipe_book_add` bodies are compared.

Generate the authenticated catalog and native aggregate as in
[JAVA-PINNED-STOCK-SHAPED-RECIPE-BOOK.md](JAVA-PINNED-STOCK-SHAPED-RECIPE-BOOK.md).
Generate the additional local saved witnesses with the same small
reference on the same bundle:

```sh
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar --catalog-saved > /tmp/stock-recipe-book-saved.tsv
```

Run `calcite.wire.PinnedStockRecipeBookTest` with the full catalog
TSV, original aggregate binary and saved witnesses TSV, in that
order. Saved witnesses SHA-256:
`87cd745607be1acad8ee458212a8850b0255a2d1ae543f6a6af00c036b75c698`.

This is an explicit data provider. It is not selected by the default
launcher, does not grant recipes, and is not connected to join or to
production authentication. The export and native packet bodies stay
local.
