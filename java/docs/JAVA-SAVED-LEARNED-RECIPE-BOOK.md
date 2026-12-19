# Saved learned recipe book

`PlayerRecipeBook.fromSaved` binds explicitly supplied player data to
a caller's resolved display catalog. A missing list, unknown key,
unsupported display or invalid setting refuses the entire snapshot.
The owner does not send a partial replacing book. This is a strict
boundary; it does not yet reproduce vanilla's diagnostics and partial
recovery for malformed data. The existing empty-book provider is
unchanged.

The accepted native fixture is the stock 26.4.1 stick recipe. Original
`Recipes.of` builds all 2,107 recipes and 1,798 displays before looking
up the stick recipe: its one display is ID 1473, group 73. It is a 1×2
planks recipe making four sticks. The original learns it, saves and
reloads it, and writes its highlighted replacing book. It then clears
the highlight, changes a tab setting, saves and reloads it again.
The test compares both packet bodies at both steps with typed Java
values. Its tiny test catalog preserves the global IDs; no catalog is
installed in the server.

Build the standalone reference as in
[JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md](JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md):

```sh
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar --learned-book \
  > saved-learned-recipe-book-779.tsv
```

The full [pinned stock catalog](JAVA-PINNED-STOCK-RECIPE-BOOK.md) now
preserves original registry order, first-seen groups and the display
sequence per recipe, including stock special recipes with no display.

## Explicit encrypted reconnect

`PreparedLoopbackService.runWithSavedRecipes` enables tab settings and marking
displays seen for one verified player in an existing supported current save.
It uses the hash-checked complete stock catalog and stock UpdateRecipes
inputs. Unknown display IDs are ignored and known read notifications clear
only that recipe's highlight, not the recipe. Both requests are silent.
The owner snapshots the book and pose together on a clean drain, then the
storage lane writes them under the original lease. A reopened socket gets
the new book from the saved player, not from a retained connection.

`PreparedSavedRecipeBookTcpTest` drives two actual encrypted local
connections using a deterministic identity verifier. It compares the
first join and reconnect against the original `--learned-book` settings
and add-packet bodies, verifies exact saved book NBT, and checks that the
prior player save remains the backup. For the test, set
`CALCITE_TEST_REGISTRY_SNAPSHOT` to the local pinned binary and
`CALCITE_TEST_STOCK_RECIPE_EXPORTS` to the directory containing
`properties.tsv`, `stonecutter.tsv` and `catalog.tsv`. See
[the complete update](JAVA-PINNED-STOCK-RECIPE-UPDATE.md) and
[the pinned catalog](JAVA-PINNED-STOCK-RECIPE-BOOK.md) for export commands.

This does not affect the default listener, create books for missing saves,
run crafting, grant or revoke recipes, or install a live reload path.
