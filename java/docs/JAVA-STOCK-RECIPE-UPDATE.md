# Typed stock recipe update

`StockRecipeUpdate` takes already decoded vanilla cooking, smithing,
brewing and stonecutting rows in registry order with resolved item
network IDs and named item tags. It builds the nine original property
sets in their fixed order, ascending and deduplicated inside each set.
A missing smithing ingredient excludes that recipe's properties;
brewing's two properties are independent. Stonecutter entries keep
recipe order and use the existing typed holder and component-free
stack codecs, not placeholder entries supplied by a caller.

The approved local 26.4.1 bundle (SHA-256
`ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`)
has 2,107 recipe JSON entries. All 382 stock stonecutter definitions
have direct item ingredients and unpatched result stacks. The
registry-wire export carries registry/tag data, not decoded recipes or
book display IDs. The recipe-book codec still needs a separate complete
catalog in registry order; this patch does not manufacture such a
catalog, open a bundle, or change any join/lobby path.

`java/tools/reference/stock_recipe_update_fixture.calx` takes nine
selected stock definitions from that bundle, keeping only the relevant
fields for brewing, and uses the unchanged pinned `Recipes.of` and
`ClientboundUpdateRecipes`. A second run omits the approved
`netherite_tool_materials` tag to verify whole-recipe omission.
The two full packet bodies are compared by `StockRecipeUpdateTest`.
This is a selected registry case, not a complete stock update capture.

Copy the fixture into `src/` at original `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
and build with Calx `34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/stock_recipe_update_fixture.calx -o /tmp/stock-recipe-update
/tmp/stock-recipe-update > stock-recipe-update-779.tsv
```
