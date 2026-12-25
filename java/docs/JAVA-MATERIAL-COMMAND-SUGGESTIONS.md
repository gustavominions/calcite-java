# stock material argument completions

Partial source port of original Calcite #1808 / CAL-165 from
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Uses the previously ported
suggestion cursor/redirect contexts with the verified stock owner paths.

* BlockState: the live `setblock` and `fill` state (not filter) arguments
  offer canonical block IDs, property-list opening, unused property
  names, equals, legal values, and the native comma/end choice. Values
  are intentionally not filtered by partial text when the property's
  value fails to read, as in the original. Integer suggestions retain
  numeric order, not lexical order. Property names and values come
  from the same immutable stock registry that the live owner parses.
  The block-prop arrays remain private.
* ItemStack: the already implemented `give` and item
  replace/fill/override with-literal paths (entity and block) offer IDs
  recognized by both the actual give parser and stock item registry.
  A valid whole item ID completes to its component-list opening.
* Names are initialized lazily for suggestion requests and sorted once,
  not rebuilt on each request. The source's no-plugin 1000-suggestion
  limit is retained for the broad resource lists; the normal response
  encoder and replacement ranges remain unchanged.

This intentionally does **not** suggest block-entity NBT, quoted
block property keys/values, block predicates/tags, item components or
arbitrary modded/provider entries. Java's current owner does not
implement all of their semantics, so exposing their native suggestions
would overstate the supported projection. Unrelated requests fall
through. The patch does not install handlers, change the tree,
execution permissions, plugin/authentication/capability behavior or
advertise new command types.

## validation

`tools/reference/material_suggestions_fixture.calx` builds the exact
original StateCodec and ItemCodecs from its builtin registries. It runs
the real parser, suggestion_context, suggest_node, create and merge.
It excludes the chest's block-entity NBT opening choice before creating
its suggestion range, because that branch isn't part of the Java live
owner, and applies the native no-plugin 1000-entry final cap. No
network/server/client activity is required.

Copy the fixture into the pinned native checkout as
`src/rig/port_material_witness.calx`, then use its pinned compiler:
`calx build --release src/rig/port_material_witness.calx -o material-witness`.
Run the executable; remove the temporary source afterwards.

45/45 native and Java TSV cases matched exactly, including both
1000-entry capped lists (2000 choices together), ranges, partial and
case-insensitive resource names, duplicate property rejection,
numeric values and redirects. Identical TSV SHA-256:
`174b2866e424f76ad2e58f4ca3802dbbda886d801dca406aba3dd7c4d5ed5a38`.
Native witness binary SHA-256:
`28c39a8829917157bc933af668b92b40619c381aaae11e1dfff33c01db36673d`.
The Java test compares small lists verbatim and the two complete capped
lists by count and digest; it also decodes every emitted suggestion
packet field at levels 2,3,4, verifies refusal of unrelated/unsupported
routes and levels 0,1,5, and applies a chosen item ID to the actual give
argument parser (canonical diamond_block).

The generator-forbidden real saved-world owner test now completes
a property value for oak stairs, applies the completed command using
the actual world-command owner, verifies its exact state before
closing, and checks the exact state after Anvil reopen. Six actual
owner edits passed, ten accumulated publications, and the prior
dimension/eye-anchor/refusal checks also remain. The following
regressions passed: StockScalarSuggestionsTest (39),
StockNamedArgumentSuggestionsTest (47), CommandParserTest,
StockCoordinateSuggestionsTest, StockLocalCommandInputTest and
StockExecutePlanTest. No whole-server performance or official-client
parity claim.
