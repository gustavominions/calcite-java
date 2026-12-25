# stock suggestion ordering

Source behavior from original Calcite #1790 / CAL-1281 at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. This is a correctness
port, not a measurement of the native #1790 optimization.

StockSuggestionOrder reproduces the original create and merge for
tooltip-free suggestions:

* Expand to the common UTF-16 range, preserve IntegerSuggestion only
  when its range is unchanged, and deduplicate exact range/text/number
  tuples. Empty sets use the original 0..0 range.
* Reproduce the native explicit HashSet bucket traversal: original
  spread hash, capacity 16 doubled above 3/4 occupancy, encounter
  order within each bucket. Comparing equal case-folded strings does
  not add a natural-order tie breaker.
* Compare lower-root strings by Unicode scalar values, not Java UTF-16
  lexical order (the supplementary/private-use witness detects this).
  Compare two integer suggestions numerically. For mixed integer and
  text, use the original step-by-step stable insertion behavior, not
  a non-transitive comparator fed to a general sorting algorithm.
* Recipe, stopwatch and trigger providers retain their existing
  filters/permission/eligibility checks. They now order/deduplicate
  before the original stock no-plugin cap of 1000. The old Java recipe
  test expected all 1791 learnable choices; it now verifies the
  first 1000, retaining the original wire packet shape.

The original supplies trigger candidates from a Fastutil-style
OpenHashMap with expected 16 / load factor .5, not the Java owner's
existing LinkedHashMap. An actual native owner witness showed a
case tie reversing because source order differed. ObjectiveSuggestionNames
ports the source key-table order for trigger completion alone,
including insert, remove/shift, grow, shrink and reload from the
same ordered saved objective rows. It is a copy-on-membership-write
projection (only objective creation/deletion), committed with the
existing save and restored on refusal. The actual objective and score
maps, packed save order, mutations, permission checks, and data access
are unaltered. No claim of native whole-scoreboard NBT byte parity or
of plugin/tooltip/mixed-plugin-provider behavior is made.

## validation

The original offline witness `tools/reference/suggestion_ties_fixture.calx`
uses the real create, merge and Scoreboard.usable_triggers.
Copy it into the pinned native checkout as `src/rig/port_tie_witness.calx`
and run `calx build --release src/rig/port_tie_witness.calx -o tie-witness`
with the pinned compiler. Run the executable and remove the temporary
source after use.

Native TSV SHA-256:
`139fd2b26f5aa32cffd8e5cdf6be6fc7f93a054c1ce8d282c2f784b228d59afb`.
Native binary SHA-256:
`bc98d05c12813b37ab0c4d9c784d3e4d142a7fe924ba394b1cf7107a56e558b4`.
The 23 fixture rows include 13 helper results and 5 pairs of
scoreboard source/response results. Small results were compared
exactly, the large groups (2667 unique choices, both created and
merged) by exact list plus digest, and the capped 1000-entry packet
by exact fields. Supplementary Unicode, common-range widening,
resize, tie order reversal, duplicates and mixed-number ordering
are covered.

StockTriggerSuggestionOrderTest checks the source projection and real
local trigger response against native in five stages: initial 12
eligible names, 64 after growth, 4 after shrink, 7 after re-add, and
7 after loading the same saved row order. Locked, non-trigger and
separate-holder scores stay excluded. A deliberately refused physical
save in a temporary fixture restored the prior key-table order
without publishing; reopening the saved file matched the native
same-row witness.

StockRecipeSuggestionsTest passed against the verified server JAR
(1791 learnable recipes, cap 1000). StockStopwatchSuggestionCapTest
passed with an actual temporary SavedWorldStart owner and 1005 watches,
1000 packet choices, correct empty range and unchanged eligibility/
membership. Existing StockTriggerCommandTest passed. Regressions for
the prior 39 scalar, 47 named, 45 material and 40 target fixtures,
CommandParserTest and StockCoordinateSuggestionsTest also passed.

No official-client, whole-server performance, arbitrary plugin
tab-completion or broader owner-state parity claim.
