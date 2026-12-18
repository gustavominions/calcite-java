# Owned-task plugin revocation

The package-local single-plugin task rehearsal has a terminal revoke
operation between trusted loans. A normal player quit removes that
session's work but allows a later owner snapshot. Revoking the plugin
instead stops further loans and owner publications, discards committed
rows and accepted regional proposals, and prevents already observed
ready IDs from firing. A poll, barrier, or late quit cannot revive it.
Revocation itself has no callback and cannot occur inside a running loan
or from a different thread.

The source boundary is the pinned loader's `disable_plugin` /
`drop_services` → `ServiceHost.remove_plugin` →
`Scheduler.drop_plugin`: the loader retires the plugin after its call
has returned, and the scheduler removes both committed and provisional
work. The Java lane projects only that task subset. It doesn't add
runtime bindings, a feature advertisement, engine execution, saved
tasks, or rescanning/reloading.

`CalciteV1TaskRevocationTest` compares the original scheduler's task
IDs, readiness, stale takes and barrier results around revocation.
The original fixture runs only `Scheduler` against one synthetic
player and plugin; it does not compile or call HostBox. Java separately
checks the idle-owner gate and re-entry after a normal quit.

Copy `owned_task_revocation_reference.calx` into `src/` in a disposable
checkout of Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80` and use
Calx `34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/owned_task_revocation_reference.calx -o /tmp/owned-task-revocation
/tmp/owned-task-revocation > owned-task-revocation-native.tsv
```
