# Pinned global plugin task staging and delivery

Copy `global_tasks_reference.calx` into `src/` of upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/global_tasks_reference.calx -o /tmp/global-tasks-reference
/tmp/global-tasks-reference > /tmp/global-tasks.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1GlobalTasksTest > /tmp/global-tasks.java.txt
diff -u /tmp/global-tasks.calx.txt /tmp/global-tasks.java.txt
```

The native executable uses the unchanged `plugin.services.Scheduler` and
`TaskBatch`, including `stage`, `stage_cancel`, `accept`, `ready` and
`take_due`. It compares the global scope only: independently scheduled
plugins, no foreign cancellation, dropped effects but spent IDs after
aborted staging, already-due ordering, same-call replacement under the
quota, cancellation after a readiness snapshot, delay zero, repeat
delivery after a late tick and unsigned i32 delay, period and callback
fields. The 59-line transcript also compares `snapshot` and `restore`:
a lent global batch spends its IDs but does not enter the snapshot, and a
restored repeat retains its due tick, callback, and captures. The original
rejects inconsistent counters, IDs, orders and quotas. Restoring a spent
final ID preserves exhaustion. The Java-only checks exercise scope
isolation, capture copies, and the 65,536-byte capture ceiling from the
original ServiceHost caller.

Java owns an explicit, detached batch; closing it without accepting
discards stage changes, while a successful acceptance commits them in
the local queue. Neither taking a task nor describing it calls code.
IDs here are the original scheduler's raw IDs, not ABI handles or live
callback grants. Snapshots are in-memory task descriptions. No owner following, region barriers,
plugin reload, disk persistence, production routing, execution or performance
equivalence is provided by this stage.
