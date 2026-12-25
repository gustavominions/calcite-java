# Independent exact capture batch checks

Source context: CAL-3036 / #1823, 645fc0c746fb484beed45a418fe4fd68597c1f11,
native revision 0a957126. Native rig workers report malformed RNG tape errors
as failed individual sessions rather than ending the whole batch, and do
not treat outputs from killed recorders as successful cached recordings.
Java has a separate binary capture comparator and a separate input-log
driver, not this native runner or RNG tape format. The existing
`replay_session.py compare` is unchanged; batch comparisons use precisely
that same strict ordered packet/marker parser independently for each
named pair.

Create a JSON manifest whose paths are relative to the manifest file
(absolute paths are also accepted):

```json
[
  {"session": "spawn", "reference": "native/spawn.bin", "candidate": "java/spawn.bin"},
  {"session": "quit", "reference": "native/quit.bin", "candidate": "java/quit.bin"}
]
```

```sh
python3 tools/replay_session.py compare-batch pairs.json
```

The report lists every session in manifest order, their independent
results, aggregate counts for match / mismatch / incomplete / error, and
an all-selected-matched boolean. File read errors and malformed captures
(including a truncated record or invalid UTF-8 marker) fail their pair
without aborting later pairs. A bad readable prefix does not receive a
match count. Invalid manifest structure, missing/empty fields, and
duplicate session names fail before comparison starts. Exit 0 only
when every selected pair is an exact capture match; exit 1 if any pair
mismatches, is incomplete or errors; exit 2 for invocation/manifest
errors. Existing single-pair exit statuses remain unchanged.

The binary format has no mandatory completion footer or embedded
seed/build identity. As for the single comparator, a whole-record prefix
of a recording cut off between records cannot be identified as such
solely by parsing it. Use only independently known successful recorder
captures with their build and scenario receipts for release gates; a
capture match is not full protocol, source or playability parity. This
does not port native killed-recorder cache eligibility, text RNG tape
comparison, or CAL-2983 realistic benchmark late-tick statistics.

Regression: standard pinned binary fixture record layout with genuinely
encoded step/status/pong and existing strict comparison tests, offline
only. Seven sessions ordered with truncated record, healthy pair, invalid
UTF-8 reference, differing byte, failed marker, absent file, healthy
pair. Exactly 2 matches, 1 mismatch, 1 incomplete, 3 errors; nonzero
aggregate exit, same individual diagnostics, both healthy pairs counted.
All-exact batch exits 0, invalid manifests exit 2, single comparator
unchanged. Four new tests plus five existing offline capture tests
passed. No listener, authentication flow, external connection or game
server timing experiment was run.
