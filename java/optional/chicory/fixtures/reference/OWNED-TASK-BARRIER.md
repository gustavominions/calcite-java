# Owned-task quota warnings

A successful loan may accept a provisional schedule even when another
region also reserved the last slot. The pinned scheduler commits in
unsigned region and submission order. `ServiceHost.settle_tasks` then
turns each rejected scheduler ID into the issued task handle and emits
one warning for its plugin. A failed loan is not queued, so it cannot
emit this warning. A second barrier does not report a loser twice.

The detached Java owner returns those warning receipts alongside the
scheduler IDs, with the original handle bits, log level and message.
The fixture lets three synthetic regions compete for two slots: it
checks readiness before and after the barrier, unsigned ordering,
within-region order, an aborted loan, stale takes and one winner
following the same session to its current region.

The native executable calls the unchanged pinned `Scheduler` directly
and projects the warning from `ServiceHost.settle_tasks` with the
original ABI's handle and warning level. It does not rebuild HostBox,
run a plugin, or send a server log. Java uses a trusted in-memory loan
and does not wire a runtime or server.

Copy `owned_task_barrier_reference.calx` into `src/` of a disposable
checkout at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Use Calx
`34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
calx build src/owned_task_barrier_reference.calx -o /tmp/owned-task-barrier
/tmp/owned-task-barrier > owned-task-barrier-native.tsv
```
