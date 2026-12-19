# Recipe-book synchronization, protocol 779

`PlayRecipeBookPackets` now models the client settings change and seen-recipe
requests (47, 48) and the server add/replace and remove packets (76, 77). The
existing four-tab settings packet (78) in `PlayRecipePackets` is unchanged.

The typed add payload supports shaped, shapeless, furnace and stonecutter
displays; positive-count component-free result/item templates; direct item and
named tag holder sets; explicit empty/fuel slots; and bounded composite slots.
It preserves placement requirements, 0-or-group-plus-one IDs, stock category
IDs, and notification versus highlight flags. The IDs are taken from a
trusted, caller-supplied display and item registry; this does not implement
loading a registry. Complex slot types, nonempty component patches and
smithing displays are refused, not silently replaced.

`PlayerRecipeBook` is an isolated per-player state model using an immutable
owner-supplied catalog. It preserves the original insertion order, separates
known and highlighted recipes, applies tab settings, clears the recipe's
highlight when any of its sibling displays is seen, skips unknown displays,
and skips already known or special recipes on a grant. Removal emits every
display of each removed known recipe and clears its highlight. The initial
snapshot is settings followed by a replacing set, with highlights but no new
notifications. A display request cannot grant recipes or craft items.

An already completed, ordinary crafting result can also be learned by its
key if its recipe disappeared after filling the result slot (CAL-1317).
This detached operation records the key and highlight without an add
packet. A later catalog containing the recipe uses its current displays.
It is not a fallback for ordinary grants of unknown keys.

No production session hook, recipe resource loader, gameplay crafting,
recipe-unlocked criterion, live reload, save format conversion or benchmark
is enabled by this overlay. `fromDecoded` accepts only a catalog and already
decoded owner data.

## Reproduction and evidence

The native corpus is a synthetic catalog processed by the actual pinned
`Recipes.of`, `RecipeBook`, `Recipes.write_entries` and packet serializers.
The fixture projects the original network glue in-process, not through a
network service. It covers all four setting tabs, normal and invalid-display
seen notifications, full or appended additions, multi-display recipes with
different output counts, a special recipe, removed and re-learned recipes,
and exact packet order. No real user data or Mojang resources are included.

Copy `tools/reference/recipe_book_wire_fixture.calx` into the `src/` of a
detached Calcite checkout at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`;
run:

```sh
calx build --release src/recipe_book_wire_fixture.calx -o /tmp/recipe-book-wire
/tmp/recipe-book-wire > /tmp/recipe-book-wire-779.txt
```

The capture SHA-256 is
`fd73f7c25285050b6e0f588ac34f277cd22be72c2b6e9c54a87c049f72de58c6`.
From the Java project, `./build.sh test` checks all 20 native bodies.
With `--removed-result`, the reference also captures two packed compounds
and four packet bodies for learning two absent recipe keys and later
restoring them. These six rows are checked by the same Java test. Their
SHA-256 is
`eee4d3f2135c86a2a4717f0b18991ae4def59edc9146a73d15510cad86b9f436`.
The independent original Mojang 26.4.1 codecs decode and re-emit all 20
without any adjustment, including the four display families and live book
flags. To reproduce locally against a checksum-verified official server jar:

```sh
python3 tools/check-vanilla-recipe-book-wire.py --bundle /path/to/official-server.jar --jdk25 /path/to/jdk-25
```

For a JRE, additionally pass `--ecj /path/to/ecj.jar`.
