# Trusted local SQLite backup terminal shutdown (CAL-3019)

Native D2621 and `src/plugin/db_copy.calx` Copier.stop / drop_copy
end unfinished database copies when their server stops. No finished
backup is announced before the copy closes; a cancelled copy leaves
nothing behind.

The existing operator-only, already loaded trusted local
`PluginHost.backupDatabase` copies its fixed owned `plugin.sqlite`
outside the host tick/callback monitor. Previously host close could
return while that backend still held an SQLite connection and its
private partial output. The copy is now a held physical receipt from
admission through actual backend return and stage cleanup. Shutdown
forbids new copies and publication for the ending owner; it waits
with the host monitor released so real cancellation and cleanup can
complete before plugin disposal and successful host close. Caller
interruption is restored only after this terminal receipt. Concurrent
close callers do not get premature success, and a copy cannot try to
close its own held host.

After a refused or cancelled copy, only known SQLite staging files
inside the same verified physical owner/directory are removed, the
stage name is removed, and the containing directory is forced. A
changed stage/parent or other foreign contents are never erased.
Failure to complete this cleanup is reported to the backup caller and
the waiting host shutdown, not announced as success. A copy which
already definitively published before shutdown keeps the existing
completed backup. Other trusted plugin admission, SQL statement,
permission, provider, data-record and write rules are unchanged.

## Actual local physical evidence

The installed SQLite 3.55 driver's real online backup was exercised
through the existing exact host copy owner in a standalone fixture
using Python's standard SQLite driver **only for the test backend**.
No new production driver, arbitrary SQL interface or dependency:
- Two actual 256-row, 1,048,576-byte payload databases and healthy
  self-contained completed copies, cold SQLite quick_check and counts.
- Two real online copies held after partial page progress with both
  connections still live. Shutdown cancellation observed by the exact
  request. Interrupted initiating caller and concurrent close caller
  both remained pending until the actual backend closed.
- Ordinary stop removed the partial staging directory and preserved
  the completed backup. New copy and self-close were refused.
- Foreign contents inserted into the second owned stage blocked
  cleanup; both waiting closes and the copy reported failure. The
  known partial database was removed and the foreign bytes remained
  intact. Both live sources were byte-identical and cold-readable.

The production JNA SQLite engine is unchanged. Its existing real
`NativeSqliteBackupTest` now exercises the same terminal wait with
its actual partial page copy. It was not rerun locally because the
pinned optional JNA dependency was absent; the physical SQLite fixture
above and existing PluginHost lifecycle/isolation suite passed locally
(JDK21 compiler-module `-source 21 -target 21` fixture workaround).

Revision #1735 remains partial: the native plugin's shared **write**
connection, updater/rollback integration, arbitrary invalid SQLite
raw fallback and Windows execution are outside this trusted local
read-only backup lifecycle.
