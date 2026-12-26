# CAL-3121: damaged primary metadata and a pending journal replacement

Native source 0a957126: `src/storage/rescue.calx`, `check_level`, and
`src/test/cal_3121.calx`, `damaged`. The latter's unchanged four-case
body was compiled and run in isolation (unused native test functions and
imports removed and main restricted to `damaged`). Pinned compiler
ff3db0faa923; original source SHA-256
`227618a1c2f7fe477d6c71f0d41d9db830051359543c3054ee953d445f80b1fd`;
targeted source SHA-256
`90d63c83fa3a253d72bf5864c39220acc1e214a82d2b441b5fa4292c2d474ccf`;
witness executable SHA-256
`cfc80bdf8ac3496e66b8ab7ae068d38c319cb2dd7cbae2c8696ae36bdb88aea3`.
Native output: `native CAL-3121 damaged() 4 physical cases ok`.

Java `RescueLevelReplacementCutTest` now verifies a real truncated
compressed primary, a valid exact-known `level.dat_old`, and a pending
current journal replacement: direct startup, marked attempt startup,
private copy (unchanged source), raw damaged primary archived under
`replaced/`, exact journal/terrain before-images, valid backup retained,
untouched neighboring chunk and second cold reopen. An actual denied
POSIX read leaves the world and journal untouched, and a subsequent
readable start recovers. Wrong/invalid backup, readable wrong root,
bounded decoder refusal, no pending level write, no journal and pending
retirement are conservative refusals.

The native no-pending-level case can finish recovery while leaving the
damaged primary and reading the previous metadata later. Java still
requires a pending current primary replacement. Native time/size-only
identity, timed retry and provider-specific recovery are not claimed.
No storage authorization or rejoin behavior changes.
