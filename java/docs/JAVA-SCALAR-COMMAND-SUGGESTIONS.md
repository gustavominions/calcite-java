# scalar command completions

Partial port of upstream #1808 / CAL-165, original Calcite
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0` (compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`).

* The existing command parser now supplies the parent node, end-of-input
  replacement start, and already-read node path. A redirect begins a new
  context. A fully read argument remains the edited argument until a space
  advances the cursor beyond it, as in native suggestion_context.
* Game-mode names, execute anchors, and time units use the existing
  SharedSuggestionProvider matching and CommandReader number scanner, not
  alternative command parsing or execution. The latter replaces only the
  portion after the numeric prefix. Native empty sets have the zero range.
* Only known owner routes are considered: gamemode, execute anchored,
  time set/add, named time set/add for the two supported stock clocks,
  and weather clear/rain/thunder. Redirects pass through the existing stock
  execute projection. Commands outside these paths fall through; existing
  plugin/recipe/stopwatch/coordinate/trigger handling is not replaced.
  The response body uses existing packet encoding without tooltips.
* This does not add command handlers, change execution bounds, change
  operator levels, or advertise commands on new command-tree nodes.
  No authentication, ABI, plugin-provider or permission behavior changed.

## validation

The offline native fixture `tools/reference/scalar_suggestions_fixture.calx`
uses the actual original tree, parse/context traversal, argument-owned
suggest_node method and merge. It installs the two vanilla clock identifiers
explicitly as the original command tests do. It **does not** exercise custom
time-marker, dynamic-registry or plugin providers. It is not a real-client
acceptance test. To rebuild, copy the fixture within the above exact native
checkout as `src/rig/port_scalar_witness.calx` and run the pinned compiler with
`calx build --release src/rig/port_scalar_witness.calx -o scalar-witness`.
Remove the copied source from the original checkout after use.

39 native cases (including redirect chains, named clocks, numeric refusal,
case-insensitive choices, a multi-byte Japanese name and replacement
ranges) matched Java exactly. Both TSV streams had SHA-256
`4b328599805a4822cdc84c9db02379e46a8a612bc9af4a588bc8da2df7e3a0d0`.
Native binary SHA-256 (this build):
`d7f75af67a30060b7ef901084fad53a36fa8c386b1b375ded3dc8c3f04c56c21`.
The Java test encodes the response bodies for each case at levels 2, 3,
and 4, verifies the exact range/text/count/no-tooltip fields, and rejects
unsupported inputs and levels 0, 1, 5.

Targeted regressions: CommandParserTest, StockCoordinateSuggestionsTest,
StockLocalCommandInputTest, StockExecutePlanTest passed. The old
StockCommandTreeTest's historical ordinary-tree fixture expects 26 nodes
but the current checkout emits 16; it fails identically before and after
this patch. An independent A/B of the full player trees for every level
0..4 gave identical bytes:

| levels | nodes | bytes | SHA-256 |
| --- | ---: | ---: | --- |
| 0,1 | 16 | 151 | 471cf63c1f043ca15a883ffc78958b6a9ea1474bf29d8f743da5efecfb85580a |
| 2,3,4 | 488 | 7818 | f7e2c6268d0076d4029b64d1de9a6004ef501cd6c92e7993c924d3787dfae6cb |

The legacy fixture mismatch is not addressed here. Remaining #1808
arguments include bool, objectives, teams/entity selectors, slots, resources,
criteria, particles, predicates, dynamic markers, dimensions and other
unported provider/owner paths. No claim of complete #1808 or full live
server parity.
