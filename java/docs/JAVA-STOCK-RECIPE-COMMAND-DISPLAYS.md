# Recipe command display counts and unlock order

Calx `0a957126`, `Network.add_recipes/remove_recipes/recipe_command`:
the count is **display entries sent**, not known recipe identities.
`map_cloning` has 8 displays; there are 1791 ordinary stock recipe identities
and 1798 displays in the authenticated 2107-entry recipe registry. A wildcard
take visits the entire registry, including a special recipe in an existing
save (no display, no count). A wildcard give learns only non-special unknown
recipes, in registry order.

Each learned row fires RECIPE_UNLOCKED before the next row and before that
batch's packet is sent. Any nested same-book reward observes the new identity
and cannot award it again. The regular command and furnace receipt use that
same existing path. The stock advancement catalog indexes the supported direct
recipe listeners (one per stock recipe) once, so wildcard award does not scan
1791 conditions for every recipe. The original permission/identity/owner
gates stay unchanged. Custom registration, reload execution and ABI are
not added.

Native `PlayerAdvancements.to_json` writes the previously loaded progress in
first-obtained chronology and newly started progress in registry order, not
award time. The verified stock ledger now writes that order while retaining
out-of-scope historical saved rows rather than dropping them; the detached
synthetic catalog remains independent.

`stock_recipe_command_fixture.calx` uses original Recipes, RecipeBook and
PlayerAdvancements with the pinned bundle. The Java native witness verifies
10 SHA-256 rows: map give 8, repeat 0, wildcard give 1790, 1792 known identities
(including an initially saved special), 1791 completion IDs in persisted
order, cold take 8+1790, empty persisted book, and 0-display special removal.
The Java tests write and reopen actual player NBT and advancement progress,
including the two-command display count, saved-special removal and cold
repeat-suppression controls.

No official-client or whole-server parity claim is implied.
