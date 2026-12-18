# Pinned plugin-global session data comparison

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`session_data_reference.calx` to that checkout's `src/`:

```sh
CALX_CHECK_THREADS=1 CALX_LTO_JOBS=1 calx build --release src/session_data_reference.calx -o /tmp/session-data-reference
/tmp/session-data-reference
```

The fixture exercises original HostBox dispatch 85/86/87/135 through the
actual ServiceHost and Store in replay mode. That mode does not read
plugin files; GLOBAL/SESSION records are in memory, and no plugin code
or async I/O operation is loaded. The fixture checks the data capability,
global key zero, flat NBT framing, retained reads and retry, distinction
between empty compound and absent record, read-your-writes and removals,
namespace isolation, commit to the fixture's ephemeral store and abort.
Its two plugin namespaces are synthetic.

Java compares the same wire/status cases on one trusted plugin namespace.
It returns detached coalesced write/remove proposals only on nonnegative
return. It uses a smaller bounded flat scalar/primitive-array NBT subset
(up to 4 KiB per record); nested/list shapes, saved records, other
owner types, region forwarding, hot restart and disk I/O are not implemented.
The default core still refuses these calls without an explicit snapshot.
The Java rehearsal never opens or persists a store.
