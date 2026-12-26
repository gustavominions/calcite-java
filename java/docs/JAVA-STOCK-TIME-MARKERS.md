# Stock clock time markers (CAL-165, #1808)

The pinned native revision `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`
runs `src/world/clocks.calx::TimeMarker.occurs_at/resolve_to` from the
actual `network.calx::move_to_marker` command owner. Both `time set`
forms use an identifier as an alternative to the numeric argument.
`custom_suggestions` shows only markers for the selected clock whose
`show_in_commands` is set. `clock_changed` sends the selected global
clock and marks it dirty even if the marker was absent or already reached.

Java now loads the six markers of its checksum-authenticated official
26.4.1 day timeline through the existing environment asset owner.
Four are visible and two integer-shorthand markers hidden from
completion remain valid explicit identifiers. The existing global clock
owner uses native truncating remainder and long progression; it keeps
the fraction on missing/already and resets it only when moving.
Rate/pause state and the game age do not change. All three outcomes
publish the current global clock before feedback, excluding dimensions
with explicit local clock overrides, as `clock_changed` does.

The existing op-only direct and named clock command routes use the
actual owner. Success/failure translations keep the native argument
order; successful player feedback follows the existing administrator
notification path after the clock packet. The actual online command
tree adds only the two executable marker argument branches and their
ask-server completions. Numeric time-unit completion stays available.
A selected non-vanilla datapack or a recording/replay leaves the marker
owner unavailable, rather than pretending its custom timeline
registry or replay dispatch is supported.

Evidence:
- `tools/reference/reproduce-stock-time-markers.sh` extracts the
  exact native marker arithmetic and native resource suggestion builder,
  matching and sorting functions. The first 174 scalar rows and 14
  suggestion-fragment rows are compared by
  `StockTimeMarkerOwnerTest`. Their SHA-256 values respectively:
  `86b174b0fe79581c12853cad87c55023b3df6c11947336388e133b2e28cc4618`,
  `af7b464678575ceec7faa44a07c05ef8137c7d883dadbee78af42737a095c130`.
  The inputs include negative time, repeated periods, signed
  32-bit-boundary crossings, visible/hidden IDs, namespaced/named
  clock routes, uppercase, full matches, nested execute, no matches.
- The actual stock world owner reads the verified bundle, executes
  missing/already/moved and hidden markers including explicit named
  clocks, verifies global clock packet contents and admin notification
  order, preserves a live local override, checkpoints the actual
  global/local NBT and reads it again after cold reopen. The two
  command-tree argument nodes survive packet encode/decode. A selected
  real marker-overriding datapack disables the stock marker route.
- Existing scalar completion (39 native rows), stock clock aliases,
  advance-time owner and per-realm plugin clock tests passed.
  The pre-existing ordinary command tree golden test has the same
  mismatch on the unmodified integrated baseline and the candidate;
  nothing in the ordinary tree projection is changed by this slice.

This is stock behavior only, without a custom time-marker registry or
recorded command replay claim. Other #1808 command paths are separate.
