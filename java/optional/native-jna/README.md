# Native plugin adapter

This optional Maven module supplies the `native` backend through ServiceLoader. Install the
Java server artifact in the local Maven repository before packaging this module. Put the module
and its JNA dependency on the server classpath to enable it.

The operator must explicitly trust the native library before selecting it. Loading a library
executes its constructors and gives it full process access. The adapter supports the C
`calcite_v1` ABI on 64-bit little-endian hosts. It cannot meter or interrupt native code,
enforce native heap budgets, or safely unload a library. Mappings and callbacks remain pinned
until process exit. A mapped path cannot be opened again in the same process. Calx native
libraries requiring Calx runtime initialization are refused.

The checked-in callback signatures are generated from `plugins/sdk/include/calcite_v1.h`.
Run `python java/optional/native-jna/generate_abi.py` from the repository root after ABI changes.
The adapter limits each callback's transferred data to 16 MiB. Calls from other threads or
outside the active invocation are rejected.

## Local SQLite online backup (CAL-3019)

A trusted host/operator embedding can request
`host.backupDatabase("ridge", "snapshot", new NativeSqliteBackupEngine())` for an already
loaded, enabled trusted local plugin. It copies only that plugin's fixed
`plugin-data/ridge/plugin.sqlite` into a new owned `backups/snapshot/plugin.sqlite`.
There is no guest SQL entry point, file/path argument, remote access, raw database file copy,
overwrite, or upload. The operator explicitly selects this optional backend, which requires
the local system SQLite library and currently refuses Windows (the NOFOLLOW guarantee).
A separate read-only SQLite connection incrementally copies pages while other connections
can commit. The result is checked with SQLite quick_check, forced and atomically published
only after completion; a stopped/reloaded plugin owner cannot publish the result.

To run the optional `calcite.plugin.NativeSqliteBackupTest`, compile the optional module's
test classes and run that standalone main with the server artifact and JNA on the classpath.
It requires a local SQLite installation. The real WAL fixture writes and rolls back rows
during the copy, reopens the resulting image, and exercises cancellation and ownership
refusal. Native async SQL callbacks, the native updater's multi-plugin backup orchestration,
and external-provider backups are separate, unimplemented paths.
