# Stock timeline query (CAL-165, #1808)

The native revision `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`
defines `ClockTimeline.current_ticks` and `period_count` in
`src/world/clocks.calx`. `server/play.calx::timelines_of` obtains
the timeline's clock and optional period in the registry. In
`server/network.calx::timeline_at`, both current and repetitions read
the timeline's own **global** clock; a per-realm clock override is
not used here. `time_command` checks the chosen clock's ID, gives
the resulting long-valued translation, and does not modify or send
the clock on query. Period arithmetic is signed truncating remainder
and division, with a wrapped 32-bit repetition count. Without a
period the result is the total ticks, and the repetition count is 0.

Java's existing authenticated official timeline loader now owns
all four stock timeline records. The direct and named clock
`time query <timeline>` / `time query <timeline> repetition` routes
use that real world owner with the existing operator-level check.
The actual online tree exposes only those two resource/repetition
branches. Completion offers the verified stock timeline registry
and the existing literal alternatives, with `repetition` after a
recognized resource. Wrong-clock and unknown-resource outcomes
have the native translation keys/argument order. Query success
does not send admin or clock updates.

Like the stock time marker owner, this route is available only with
the vanilla-only pack selection and no recording/replay, not a
custom timeline registry. The numeric command result/store
machinery and parser-context diagnostics are not claimed.

Evidence:
- `tools/reference/reproduce-stock-timeline-query.sh` extracts the
  actual native `ClockTimeline` methods and resource suggestion
  builder/matching/sorting helpers. The 96 arithmetic rows include
  both signs, period boundaries, no-period timeline, signed-int
  crossings and repetition wrap. Their SHA-256 is
  `4c61ae6ba7a06ced76b8588da4f522da403f78b4f63171bf29dc986d109bf1d7`.
  Fourteen suggestion rows, including literal alternatives,
  named-clock aliases, nested execute, complete and partial
  repetition, have SHA-256
  `20058485b7743fa9c01fdcdb24d1c6c350dbbb4c6470708c9b486c00e91df146`.
  Both match the Java focused test.
- `StockTimelineQueryOwnerTest` exercises the verified registry
  and the actual stock clock world owner. It sets a global time
  beyond the signed-int range and a conflicting local override,
  verifies direct and named queries against the untouched global
  reading, both wrong-clock/unknown-resource refusals, feedback
  suppression, permission, and absence of clock/admin packets.
  The tree's two argument branches survive the real wire codec.
  Physical global/local clock bytes and their modification times
  are unchanged after querying and clean close; both values
  reopen correctly.
- Existing stock marker owner, 39-row scalar completion, stock
  clock aliases and advance-time owner tests also pass.

This adds a stock functional slice, not complete #1808 or
playable-server parity.
