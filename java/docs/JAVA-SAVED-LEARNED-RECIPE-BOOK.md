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

The catalogue worker must still preserve original registry order,
allocate groups at first occurrence before considering displays,
retain the complete display sequence per recipe, and assign no
display to special recipes. Java still needs smithing, dyed and
imbued results, transmutation variants and patched item templates
before it can represent the entire stock catalogue.
