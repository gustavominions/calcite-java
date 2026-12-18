# Explicit saved empty recipe book

The pinned save writes `recipeBook.recipes` and
`recipeBook.toBeDisplayed` as lists. When both are explicitly empty,
`SavedEmptyRecipeBook` can supply the initial four recipe tab settings
and the replacing book-add packet with zero entries. False settings
may be omitted in the save. The stock settings codec reads numeric
booleans; unsupported field values or extensions are not treated as
stock data here.

A missing or malformed book, an absent list, or either list containing
anything is outside this lane. Those cases do not generate an empty
replacement. A learned recipe still needs a complete display catalog.
The adapter does not load a save path, replace book state elsewhere,
or change the lobby.

The native `--fresh-book` fixture uses all 2,107 decoded stock recipes,
then actually calls original `RecipeBook.pack`, reads that same saved
NBT with `RecipeBook.loaded`, and emits both original packet types.
The original sends the replacing book-add even with no entries. The
fixtures include both the default tabs and two saved permutations
covering all eight flags.

Build the same standalone reference as in
[JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md](JAVA-PINNED-STOCK-RECIPE-PROPERTIES.md):

```sh
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar --fresh-book \
  > saved-empty-recipe-book-779.tsv
```

`SavedEmptyRecipeBookTest` reads the original saved NBT snapshots and
compares each settings and book-add body byte for byte.

An explicit prepared owner can combine these saved-player inputs with
the separately verified stock update:

```java
var recipes = PreparedJoinPresentation.Recipes.fromPinnedStock(stockUpdate, placed.savedData());
```

No default is installed. An empty optional means the supplied save
does not have a supported book. With the registry snapshot, properties
export, stonecutter export and original update body supplied as four
arguments, `calcite.runtime.PreparedStockRecipesTest` compares all three
wire bodies for each original saved-player fixture.
