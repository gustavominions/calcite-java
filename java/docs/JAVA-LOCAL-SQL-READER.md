# local SQLite read worker

A bounded local Java host query lane now exists beside the existing SQLite
online backup owner. Only an explicitly enabled trusted PluginHost identity and
its current incarnation may submit work, directed to the fixed existing
`plugin-data/<id>/plugin.sqlite`. The host issues the request; the guest SPI,
native and Wasm ABI, grants and feature masks are unchanged. No new database,
arbitrary path, attached database, write statement or extension is admitted.

One platform worker executes queries outside the tick/callback monitor, with
a bounded 32-entry queue. The optional local JNA backend opens SQLite read-only
with NOFOLLOW (Linux only), compiles exactly one statement, checks the
SQLite authorizer against physical ordinary tables and a confined function
set, and binds typed null/integer/finite-real/text/blob parameters. Results
are typed immutable rows with explicit byte/row/column caps. Ordinary table
metadata and source file identity are checked; the existing backup owner's
same directory/sidecar checks are reused. Multi-statement tails, mutation,
PRAGMA, ATTACH, virtual/shadow tables and load extensions cannot acquire new
access through this reader.

This implements the concrete native CAL-3170/#1792 read-only lane's relevant
time limits: SQLite busy timeout 100 ms, worker thread CPU budget 500 ms,
independent wall deadline 5000 ms, and a cancellation/interrupt lane.
The progress callback checks actual worker CPU and the wall/cancellation
watch can interrupt the currently open SQLite connection, never a closed
handle. CPU clock unavailability is refused, not silently charged as wall
time. A successful result is only accepted while the same plugin incarnation
and physical database identity still hold. Reloading a manifest ID does not
revive its stale query.

`calcite.plugin.NativeSqliteQueryTest` uses the real native SQLite library and
a real ServiceLoader trusted plugin, with an existing physical WAL database.
A 740 ms held-worker delay before the SQLite step survives and the independent
host tick runs; an actual recursive statement hits the 500 ms CPU cap and a
separate 5.2 s held operation hits the wall cap. Typed exact reads, query
confinement, result cap and same-ID unload/reload cancellation are verified;
the source remains unchanged. This is not the full native writable SQL
worker, shared file/SQL scheduler, guest async callback ABI or Windows
backend; those remain outside this admission.
