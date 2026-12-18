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
launcher and does not grant recipes or change production authentication.
The export and native packet bodies stay local.

## Prepared saved-book inputs

An owner that already has the committed placement can explicitly use
`PreparedJoinPresentation.Recipes.fromPinnedSavedBook` on its existing
prepared turn. It uses the same profile and committed-placement check
as the prepared border, then reads only that placement's saved data.
The typed entry serializer builds the replacing packet directly.
No file or user-provided book is substituted at this stage.

The stock update stays before the permission event and commands, then
the original sends recipe tab settings followed by the replacing book.
`calcite.runtime.PreparedLearnedJoinRecipesTest` checks that packet
order and compares those three bodies for a freshly saved book,
an empty saved book with nondefault tabs, a special-only book, and a
mixed learned book. Use the authenticated registry, property export,
stonecutter export, original update body, complete catalog and native
saved witness as its six arguments.

An absent file and an incomplete saved compound are not distinct in
this bounded placement view. Neither is treated as an empty saved
book. Unknown IDs, missing lists and unsupported saved flags also
produce no prepared book. The existing fresh-only adapter is unchanged.
