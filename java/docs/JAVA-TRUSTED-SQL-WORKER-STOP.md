# Trusted local SQL worker terminal ownership

Native Calcite `0a957126`, `plugin.async_io.AsyncIo.stop`, cancels its
operations before asking the driver to stop; the driver joins the Worker,
which closes its cached SQLite connections before the stop receipt. The
ordinary local Java read lane previously only requested executor shutdown.
`PluginHost.close` could dispose the plugin and report success while that
worker still held a live database. An executor termination hook is also not
guaranteed to run on the connection's own worker thread.

The existing trusted, fixed-path, read-only lane now stops admission, drains
queued queries without running them, interrupts the live owner and queues a
terminal connection-close turn on the same worker. The host waits for the
executor's terminal completion, releasing its monitor for cancellation checks
and physical cleanup. A same-worker self-close refuses instead of trying to
join itself. Concurrent and interrupted host closers wait for the same actual
receipt; an explicit physical close failure remains an error on repeated
host close. Active results observe the ending owner and queued reads fail.
Already accepted local future continuations remain detached from the worker:
shutdown does not join arbitrary caller code or dispatch a guest callback.
No permissions, SQL grammar, guest ABI, capabilities, paths or backend
selection change. The existing bounded queue/session limits remain.

`trusted_sql_stop_fixture.calx`, compiled against the exact pinned Calx
`ff3db0faa92327a95489169732761d34c24ce9a7` with LLVM 23.1.5, seeds an actual
SQLite database of two rows (7, 8). Native AsyncIo opens a read transaction,
returns the actual aggregate (2, 15), queues a read and pauses its worker
using the native fixture hook. Another connection's exclusive lock is refused
while stop is waiting. The native terminal receipt cancels the queued read,
releases the lock and allows a fresh cold read, with no change in physical
source bytes. The native three-row trace is the checked fixture resource;
its physical 8,192-byte SQLite source SHA-256 is
`837affe07e87455ab0a167800714f3e710604f4f0110acfb35e4e4bf8ba807be`.

`TrustedSqlWorkerStopTest` exercises actual isolated trusted SPI JARs through
`PluginHost.queryDatabase` with the installed SQLite 3.55 standard Python
fixture backend (not the optional production JNA driver). A real read-only
transaction remains open across the active read and independently held
physical close. The source stays locked until the worker actually closes it;
both host close callers wait, the queued read is never run, the ending read
fails, no plugin unload runs early, and a same-worker self-close refuses.
The same native trace, cold `PRAGMA quick_check`, row aggregate, and complete
source bytes match. A separate idle-session terminal close refusal is delivered
to both concurrent callers and repeated close; the backend's actual physical
release and fresh same-ID cold read are verified. The previous Java owner
fails `host acknowledged while actual query was held`. The existing physical
SQLite backup shutdown fixture passes unchanged; pinned optional JNA is not
installed in this environment, so this does not claim its execution.

This closes the terminal lifecycle of the already admitted local read lane,
not the full native shared writable SQL/file scheduler, transactional guest
ABI, hot-restart handoff, Windows driver or full #1792 parity.
