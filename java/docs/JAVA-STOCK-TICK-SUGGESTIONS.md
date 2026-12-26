# Stock tick command suggestions (#1808 / CAL-165)

In the native revision `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`network.calx::custom_suggestions` supplies the rate default (20),
step durations (1t, 1s), and the sprint examples (60s, 1d, 3d).
`dispatcher.calx::suggest_time` also supplies unit candidates after
a parsed float. They can have a narrower replacement range than
the custom whole-duration suggestions. Native `create` and `merge`
combine these with the stop literal and remove duplicated wide
suggestions; root tick subcommands are literal siblings.

The actual online Java suggestion callback now routes the stock
operator-level-three tick tree through the existing native ordering
and matcher code. Permission, execution and tick owner are unchanged.
The same parser context can reach the implemented tick command after
a supported execute redirect. No additional tree nodes or permission
are introduced.

`tools/reference/reproduce-tick-suggestions.sh` extracts the actual
native source custom provider, reader/float parser, generic time
suggestions, matching, create and merge routines. All 55 range and
text rows match `StockTickSuggestionsOwnerTest --witness` byte-for-byte,
including whole-duration vs suffix-only replacement, duplicates,
literal alternatives, incomplete numbers, negative/decimal prefixes,
uppercase, complete matches, and nested execute including UTF-16
context. SHA-256:
`81bc7c498d3dc7b944ad63433a75069550a0bff95858f9bbac7323467ae0af2d`.

The focused test also applies the suggestions to the **actual existing
TickRate command owner**: selected rate, frozen step duration,
suffix-unit step duration, step stop, sprint duration and sprint
stop. It checks the accepted state, remaining step count, sprint
report, operator guard, and actual tick command tree wire projection.
Existing LiveTickStepTest, LiveTickSprintTest, LiveTickQueryTest, and
39-row StockScalarSuggestionsTest passed. Completion is not command
execution validation of a malformed numeric candidate, nor complete
#1808 parity.
