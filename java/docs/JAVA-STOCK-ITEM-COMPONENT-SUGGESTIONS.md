# Stock saved component suggestions

Calcite CAL-165 / #1808 (`src/command/dispatcher.calx` `suggest_item`,
`item_suggestion`, and `component_type`) tracks the last suggestion state
of the item parser. Its component type cursor returns to the identifier
start after an unknown type. It offers `!` and matching saved component
IDs with `=`, a removal type without `=`, the separate assignment
literal, then `,` and `]` after a valid value or removal. The duplicate
component cursor is retained after the second identifier exactly as in
native. The existing strict command parser still refuses duplicates.

The actual projected stock scalar completion dispatcher now follows
these states for `/give` and the six already-advertised `/item
replace|fill|override entity|block ... with` argument paths, including
supported execute redirects. The current stock item registry, existing
value-reader dispatch and actual saved component representation provide
a 92-name intersection; wire-only components and unavailable codecs
are not advertised. Names use the existing native resource matching
and response ordering. Component values are checked by the existing
`CommandItemArgument.validate` with stock registry snapshots, not by a
new parser or guessed SNBT shapes. The owner still checks the complete
item patch, value/stack invariants and authorization at execution.
No new parser/command tree, targets, permissions, item or plugin
capability have been introduced. The broader native saved-component
registry, especially unsupported codecs and custom registry components,
and ItemPredicate's own visitor remain outside this focused projection.

`StockMaterialSuggestionsTest`: all four source fixture rows from
`src/test/commands.calx` 1609–1612 exact, plus 17 source-state cursor and
choice cases across the projected paths, all at levels 2/3/4 (63 checked
packet responses), four full projected list/cursor checks, low/high
permission controls, existing material regressions, and completed
max-stack choice accepted by the actual live give parser. The shown
92 names are scoped to this Java owner, not a claim of native total.
`StockBlockItemCommandTest`: applies the actual completion text for
`damage=3` to a chest sword and validates both live viewers' slot
publication; applies completed `max_stack_size=5` to three diamonds in
real held chest slot14 and reopens its physical Anvil image with the
same component and count. Existing cross-region chest/barrel, mutation,
permission/refusal and cold tests pass using pinned official assets.
Scalar, slot, target, named, coordinate and recipe suggestion suites
also pass. Native #1808 remains partial.
