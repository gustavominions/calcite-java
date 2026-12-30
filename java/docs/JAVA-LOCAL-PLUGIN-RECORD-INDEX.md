# Local plugin data record index

Native `src/plugin/storage.calx` `Storage.has`, `put`,
`end_sessions` and `flush` keep session records separate from saved
file entries. Session retirement operates on transient owners only;
saved physical files remain dirty/flushable independently. The Java
CJP1 owner's former combined map scanned all retained records for each
callback transaction to reconstruct its existing quota, including
records untouched by the callback.

This ports the lifetime-separated in-memory ownership to the existing
local record owner, with independent conservative saved and session
byte counters and a combined record count. A transaction validates its
complete touched-key delta before changing either map. The 16,384-record
and 64 MiB file quota, eight-byte header, per-key modified-UTF bound,
one-mebibyte record limit at callers, staged transaction limits, owner
keys, copies, dirty-state semantics and physical source/tombstone/force
checks are unchanged. Loading the Java-only CJP1 image reconstructs
the conservative accounting, including the existing behavior where a
physically valid older image may need a removal before its runtime
quota admits a new transaction. The snapshot still serializes exactly
the same sorted saved keys; no session records are written. All
changes execute within existing trusted callback/loan owner and
authorization; no new guest import, provider, authority, path,
persistent format, local writer lane or journal scope is introduced.

Actual `PluginDataRecordIndexTest`: trusted local ServiceLoader host
preloads 16,380 real physical saved records, adds four session records
(up to 16,384 jointly), and exercises independent same-name lifetime,
two complete over-quota callback refusals, remove/add at full quota,
world/chunk and player session retirement/reclamation, exact 16,382
sorted saved records on durable flush and actual cold trusted host
reopen. The same test passes the previous implementation. Additional
exact existing internal transaction boundary covers 64 valid
per-record-bounded values precisely at the conservative 64 MiB limit,
+1-byte mixed transaction rejection without partial modification,
combined saved/session quota, and session reclamation (memory only;
no redundant 64 MiB disk image).

Same actual trusted host, same JDK 21, two available processors, fresh
JVM A/B/B/A/A/B with 256 warmup and five measured groups of 512
callbacks on the 16,380-record saved store. Each callback changes one
existing record; every fork flushes and checks the complete physical
file against the independent expected bytes. Baseline wall medians
126.381/78.342/124.354 ms; candidate 39.631/22.513/58.857 ms, all three
pairs favor the candidate. Median of fork medians wall
124.354 -> 39.631 ms (3.14x); current-thread CPU
108.349 -> 39.579 ms (2.74x). Median caller allocation
7,508,016 -> 7,639,040 bytes per group (+1.75%), not a memory gain.
Shared host noise is visible; this measures a real local record
callback, not server tick or Calx-vs-Java performance. Time complexity
of quota accounting changes from total retained rows to touched rows;
session expiry no longer scans saved records.

Regressions: `PluginHostTest`, `CalciteV1SessionDataTest`,
`PluginRecordTombstoneTest`, `PluginDataWriterLanesTest`.
Native source establishes the separate owner semantics but there is
no new native binary execution or claim of native NBT format parity;
the Java CJP1 transaction quota is deliberately preserved. No
outstanding upstream revision is marked fully closed by this change.
