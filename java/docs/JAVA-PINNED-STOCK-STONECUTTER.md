# Pinned stock stonecutter

This is the complete stonecutter subcatalog of the vanilla 26.4.1
stock pack: 382 recipes, each a direct single-item input and an
unpatched item template. Results have counts 1 (234), 2 (108), 4 (32)
or 8 (8). The list keeps the original recipe registry order, not item
ID order or archive insertion order.

Generate the detached data from the exact local server bundle. The
exporter checks the bundle's SHA-256 before opening it; no Mojang rows
are shipped. Java explicitly loads the resulting file, checks its hash
before parsing, resolves the entries against its built-in item IDs,
and checks the complete count-prefixed wire digest. It offers only the
ordered rows and the stonecutter body. The nine other recipe property
sets, player recipe-book catalog, and lobby are not loaded or changed.

```sh
python3 java/tools/extract-stock-stonecutter.py /local/server-26.4.1.jar /tmp/stock-stonecutter.tsv
```

For the independent native check, copy
`java/tools/reference/stock_stonecutter_reference.calx` into `src/` of an
unchanged Calcite checkout at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
and use Calx `34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/stock_stonecutter_reference.calx -o /tmp/stock-stonecutter-reference
/tmp/stock-stonecutter-reference /local/server-26.4.1.jar > /tmp/stock-stonecutter-native.txt
sed '$d' /tmp/stock-stonecutter-native.txt | cmp - /tmp/stock-stonecutter.tsv
tail -1 /tmp/stock-stonecutter-native.txt | cut -f2 | xxd -r -p > /tmp/stock-stonecutter-native.bin
```

The reference uses the original pinned local archive reader, resource
ordering, recipe codec and `Recipes.of` wire serializer. It does not start
a server or execute the JAR. The exported table SHA-256 is
`260c3f30ca6852616b781eb6f0b71966d1045ea6ad07a3ceda0648f9b7ea3b72`;
the 3,169-byte wire body SHA-256 is
`190ee0019d742084a4f15d1899110c7ed3cf4ccc0ac509efe36d2d84f577d04f`.
For the direct comparison in Java, run
`calcite.wire.PinnedStockStonecutterTest /tmp/stock-stonecutter.tsv /tmp/stock-stonecutter-native.bin`
against built test classes.
