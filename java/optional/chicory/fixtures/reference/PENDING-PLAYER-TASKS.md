# Pinned provisional regional task cancellation for a player

Copy `pending_player_tasks_reference.calx` into `src/` of upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/pending_player_tasks_reference.calx -o /tmp/pending-player-tasks
/tmp/pending-player-tasks > /tmp/pending-player-tasks.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1PendingPlayerTasksTest > /tmp/pending-player-tasks.java.txt
diff -u /tmp/pending-player-tasks.calx.txt /tmp/pending-player-tasks.java.txt
```

The executable uses the actual `plugin.services.Scheduler` reservation,
acceptance, `stage_cancel` and barrier methods. It compares player tasks
already accepted into a region's provisional outbox, before barrier
settlement. A matching plugin in the issuing region needs no guard. In a
different region, both the guarded player's full UUID and the exact
submitted session handle must match. The vector changes the generation
while keeping the same slot, and separately changes the UUID while
keeping the same session handle. It exercises wrong plugin, no region,
unknown ID, missing handle, duplicate cancellation, a discarded batch
with a later retry, and an accepted cancellation. The unrelated task is
still present after the actual native barrier; its callback is never
run.

The Java boundary takes trusted task and caller snapshots and returns
only detached cancellations with the issuing region. Its Java-only
checks exercise snapshot validation, thread/loan expiry, and the fact
that previewing cannot change the supplied rows. The raw scheduler
`not_found` status is not the ABI `stale_handle` mapping. Global,
already-committed, same-batch-only and nonplayer tasks are outside this
slice. There is no production owner lookup, player read, cancellation,
callback execution or scheduler hook.
