# stock named argument completions

Additional partial port of original Calcite #1808 / CAL-165 at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. Depends on the scalar
completion/redirect-context port. The same selection, matching and packet
encoding is used; the following owner-supported argument types are added:

* Dimension: `execute in` uses the exact stock dimension set already
  recognized by that executor, intersected with the levels actually
  owned by the current world. The existing read-only level lookup is an
  owner-map lookup; no ticket, generation or player transfer occurs.
* Resource: `time of` uses the verified world-clock registry's entries
  intersected with the two supported clock names. Prefixes can match a
  namespace, a path or a path component when the namespace isn't typed,
  just as native filterResources does. No invented custom IDs.
* TeamColor/HexColor: the existing player waypoint-color owner gets
  the sixteen colors with native named-part matching, alongside the
  `hex` and `reset` literal siblings (literal prefix-only matching).
  Hex-color examples are F00 and FF0000. Equal typed choices are
  omitted; all choices are sorted without regard to case.

Dimensions and registry names are obtained on demand only for relevant
requests. The scalar helper does not need external data for color, mode,
anchor or plain time-unit requests. Named-time parsing uses the same
supported registry set. Unsupported routes fall through without
advertising anything. The permission checks, advertised command tree,
command execution, authorization, plugin and authentication behavior are
unchanged. This handles explicit server suggestion requests; it does not
claim full protocol translation, dynamic registry admission, arbitrary
waypoint targets, or all of #1808.

## verification

The fixture `tools/reference/named_suggestions_fixture.calx` invokes the
current original parser, suggestion_context, suggest_node,
Suggestions.create and merge. The fixture supplies Known.dimensions
and world_clock resources explicitly, both the full stock list and a
subset. It excludes custom/plugin suggestion providers, as in the earlier
scalar fixture.

Copy the fixture into the pinned native source tree as
`src/rig/port_named_witness.calx`, use its pinned compiler, then
`calx build --release src/rig/port_named_witness.calx -o named-witness`.
Run without network or a live server. Remove the temporary native source.

47/47 cases compared exactly (40 full, 7 subset). Identical Java/native
TSV SHA-256:
`1189ffa56616a79aaced7485167e4bfa8d146453bda5292b6c05fb6bf86f239e`.
Native build binary SHA-256:
`9725abb77eb036744fc51ef8cc6b999ae9479559a7583bcca0baa009ea1184e8`.

StockNamedArgumentSuggestionsTest verifies exact ranges, ordered strings
and actual Java response packet fields for levels 2..4; rejects levels
0/1/5, unsupported routes and unavailable registry/owner names, and checks
that irrelevant inputs never invoke the suppliers. Existing 39-case
StockScalarSuggestionsTest, CommandParserTest,
StockCoordinateSuggestionsTest and StockExecutePlanTest still pass.

The real saved-world StockLocalBlockCommandOwnerTest now also asserts
that only its owned Overworld is suggested, before chunk admission.
Its existing generator-forbidden fixture, five real block edits, ten
publications and Anvil reopen all passed. No official clients, remote
services, new command permissions, or performance claims.
