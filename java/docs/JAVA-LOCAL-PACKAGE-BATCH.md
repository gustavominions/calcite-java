# Bounded local package inspection batch

An explicit offline-only command checks selected local `.calcite` files:

```sh
java -jar calcite.jar --inspect-plugin-batch all ONE.calcite TWO.calcite
```

The supported modes are `structural`, `metadata`, `builds`, and `all`.
The combined mode runs native format/descriptor and ordinary typed
manifest checks on the same canonical CRC-verified inflated stream and
archive digest; separate full scans for those two checks are unnecessary.
Their results retain the exact same archive receipt. Input order controls
report order, not completion order.

The local-only owner applies the native `directory.limits.Inspections`
default ceiling of two concurrent inspections. A single-file command
uses the same capacity as batch workers. The fixed rolling two-task
window advances when either actual file finishes, and never queues an
unbounded set of work; the operation selects at most 64 distinct explicit
local paths. This is not a server's request queue or an account quota.

A worker obtains a local slot after the basic regular-file/size gate
and before opening or allocating its central directory. It then validates
canonical local and central headers, complete declared extents and raw
size limits on the same file, before admitting the declared body for
inflation. At most two native upload-sized raw extents may be active;
this is accounting, not an allocation of the full extent. Both checks
retain their original streaming buffers. The owner's lease remains held
until the actual file inspection finishes/fails, including the typed
metadata result; cancellation does not retire another worker's live lease.
Over-capacity direct local calls refuse without a wait.

`LocalPackageInspectionBatchTest` compares the native pure
`Inspections` worker-count reference (seven rows), exercises the real
local preflight under occupied capacity and six physical archives, checks
stable result order, simultaneous bounded ownership, one receipt for
combined checks, layout/metadata failure, duplicate/cancel refusal and
the real CLI. The existing structural, metadata and build check meanings
are unchanged. This is a local resource-bound adaptation of D2649 only:
the directory's HTTP header/route admission, sessions/accounts,
credentials/quotas, proxy and upload/download service are intentionally
not implemented. No network, plugin activation, loading, trust grant or
external submission is performed.
