# Pinned stock recipe property sets

The local export contains the 438 cooking, smithing and brewing recipes
contributing to the original nine `update_recipes` property sets. It keeps
only each original recipe key, kind and property ingredients. The Java
adapter verifies the export digest and uses the authenticated 26.4.1
registry snapshot for the six bound item tags and the built-in item IDs.
The resulting set sizes in original order are 37, 19, 11, 163, 62, 9, 9,
3 and 22; members are distinct and sorted by numeric ID.

This exposes only the typed property sets and their count-prefixed wire
section, not an entire `update_recipes` packet. The stonecutter
subcatalog and complete recipe-book/display catalog remain separate.
No archive is opened at runtime, exported Mojang data bundled,
or lobby input created.

Generate the local ingredient source table from the exact approved
26.4.1 server bundle. The exporter verifies its SHA-256 before opening it:

```sh
python3 java/tools/extract-stock-recipe-properties.py /local/server-26.4.1.jar /tmp/recipe-properties.tsv
```

For independent comparison, put
`java/tools/reference/stock_recipe_properties_reference.calx` into `src/` of
the unchanged Calcite checkout at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
and use Calx `34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/stock_recipe_properties_reference.calx -o /tmp/stock-recipe-properties-reference
/tmp/stock-recipe-properties-reference /local/server-26.4.1.jar > /tmp/recipe-properties-native.txt
sed '$d' /tmp/recipe-properties-native.txt | cmp - /tmp/recipe-properties.tsv
tail -1 /tmp/recipe-properties-native.txt | cut -f2 | xxd -r -p > /tmp/recipe-properties-native.bin
```

The reference uses the original ordered bundle resource list, item-tag
loader, recipe/component codecs, `Recipes.of` and `ItemSet` wire format.
For the smithing trim codec it supplies the original trim-pattern names
in registry order, without loading their display data. The exported
table SHA-256 is `39ab6603bf8c67e3bca66596974f15b0c207add581f7c2c77097285dbf4f0a40`
and the 869-byte native property section SHA-256 is
`ca57d10a2469361bd85f7176d2bfcae1bdc949be8b04f34545fd561243ba0c48`.
Run the test class `calcite.wire.PinnedStockRecipePropertiesTest` against
built classes with the local table, verified registry export
(`registry-wire-779.bin`) and native binary as its three arguments.
