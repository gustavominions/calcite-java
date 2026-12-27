# Stock loot table and block-type resource completion

Native CAL-165/#1808 `src/command/dispatcher.calx` uses
`suggest_registry` for the `Loot` argument's reloadable table registry
and `suggest_block(..., testing=true)` for block predicate IDs. The
native `src/test/commands.calx:2019` fixture expects `rig:dirt` at
`19..19` for the synthetic `/loot give @s loot ` registry. Java's
actual projected `loot give <players> loot <table>` path (pinned node
1861) now offers resource names using the existing resource match, sort,
UTF-16 replacement range, and 1000-response cap. The exact already-loaded
verified stock `StockBlockLoot` documents supply immutable sorted
canonical `minecraft:` names; bound sequence/lens copies share that
same list. No reloadable custom registry, table compile/evaluation,
random-sequence advance, world mutation or new command tree/permission
is introduced by suggesting a registry entry. Existing context-dependent
loot execution refusals remain; a known table name is not an assertion
that every table is executable with detached command context. The
unprojected spawn/fish/replace loot targets and inline SNBT suggestions
are not admitted. Lookup occurs only at the matching projected parser
node, including supported execute redirects; no lookup for unrelated
prefixes, low permissions or unsupported paths.

`StockMaterialSuggestions` also covers the existing plain block-type
filter owner for `execute if|unless block` (nodes 55/127), direct
`fill ... replace` (1367), and direct `clone ... filtered` (395). Those
execution paths compare stock block types, not arbitrary state/tag/NBT
predicates. Thus only the actual stock block names are suggested: an
already recognized type has no further projected property/NBT choices;
`#`, `[`, `{`, unsupported strict/filter subpaths are left outside.
The same pinned block registry and resource ordering/cap as the
existing block-state completion are used. No advertised tree or target
changes. Existing execute-run condition behavior is tested; native
standalone terminal block condition feedback remains unimplemented.

`StockLootTableSuggestionsTest` verifies the original native synthetic
fixture plus eight range/order/packet cases at all three operator levels,
permission/unsupported branch refusal and zero unneeded lookups.
`StockInlineLootCommandTest` separately enumerates the 1473 authenticated
official archive loot table names and compares the actual owner list,
SHA-256 `4cf99b7fce405eb338f245b68d28e193f348e69003f3d8504d46ad01087bb180`
over `|`-joined canonical names, exact first-1000 cap. The actual
`cat_morning_gift` selection alone changes no RNG/sequence/inventory;
applying the chosen name to the existing command uses the correct named
sequence and real inventory/packet owner, matching the independent
named table execution. Existing warning, context, seven refusal and
recipient controls pass.

`StockMaterialSuggestionsTest` adds nine type-filter rows (including
three exact capped lists), all three operator levels and packet encoding.
`StockLocalBlockCommandOwnerTest` consumes selected `minecraft:stone`
through real held saved terrain: true execute-run writes while false
unless-run doesn't, filtered clone copies one cell and skips another,
filtered fill replaces only stone and retains dirt. Five additional
actual block edits, ten total publications in the combined fixture,
and physical cold Anvil states verified. Existing permission and
coordinate/anchor controls pass. Six other suggestion suites also pass.
Native #1808 remains partial; no complete native registry or predicate
argument coverage is claimed.
