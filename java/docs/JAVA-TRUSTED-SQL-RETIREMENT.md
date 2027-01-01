# Trusted local SQLite operation retirement

Native Calcite `0a957126`, `plugin.async_io.cancel_all/drop_plugin`,
removes the old incarnation's operations newest first, signals cancellation
and closes its worker-owned database. The native `plugin_io` fixture also
requires a cancelled statement to leave an otherwise-current connection
usable and unrelated owners progressing. The Java local read worker already
refused stale results, but its queued cancelled/retired reads could retain all
32 queue slots and 33 outstanding permits until a held SQLite query returned.
A healthy peer or newly loaded instance could not submit any read meanwhile.

Individual caller-cancelled queued futures now relinquish the slot only
if their exact task is actually removed; pressure reclaims already cancelled
queued work even if an arbitrary caller continuation delays notification.
Retirement removes the exact old incarnation's queued tasks newest first,
completes those futures as ended on detached completion turns, and preserves
others. Submission checks the existing lock-free LocalOwnerReceipt under
the lane's admission fence, including a late parameter copy after the same
ID is reloaded. Successful same-ID admission never reuses retired ownership.
The old active physical operation still consumes its original permit until
it actually finishes. The fixed 32 queue / 33 outstanding / 32 session limits,
worker-only connection closure, exact physical paths, read-only statements,
trust and guest capability checks are unchanged. An individually cancelled
statement returning normally cannot publish its result; an otherwise
current connection with unchanged physical identity is still reusable.
No arbitrary caller continuation is executed under the lane or host lock.

`trusted_sql_retirement_fixture.calx` is compiled against the pinned Calx
`ff3db0faa92327a95489169732761d34c24ce9a7`, LLVM 23.1.5. Native AsyncIo
opens actual read transactions on two synthetic databases, reads aggregates
(2, 15) and (2, 25), submits the native fixture's real recursive VM query,
cancels it and confirms reuse and held lock. A paused worker receives 32
old reads: sixteen cancelled explicitly and sixteen retired by native
`drop_plugin`; a healthy peer and fresh same-ID read survive in order.
The old database's lock is released while the sibling's remains held.
Both fresh cold reads and physical source bytes are unchanged. The four
native trace rows are checked as a fixture resource. The two 8,192-byte
SQLite source SHA-256 values are:

- alpha `837affe07e87455ab0a167800714f3e710604f4f0110acfb35e4e4bf8ba807be`
- beta `39c70c5aca2196f063659c4597f467c7e9f2ccada49e1a9020c5386932b3b098`

Both pass independent cold SQLite quick_check. `TrustedSqlRetirementTest`
uses actual isolated trusted SPI JARs and the available standard SQLite
3.55 Python fixture backend, not the optional JNA driver. A held active read
is cancelled but keeps its original permit; 32 individual queued cancels
are reclaimed before it returns. The otherwise-current connection is
reused. A subsequent full old queue is mixed-cancelled/retired while its
actual physical read is held, including a blocked caller continuation and a
late admission captured before reload. None execute; a healthy sibling and
new same-ID read are admitted and execute after owner release.
Both actual connection counts, held/released physical locks, native four-row
trace and complete source bytes are checked. The previous Java owner fails
with `local SQL queue unavailable or full` after all queued reads cancel.
The existing real SQLite shutdown fixture still passes. No JNA execution
claim, guest SQL/writes, shared native worker breadth or full #1792 parity.
