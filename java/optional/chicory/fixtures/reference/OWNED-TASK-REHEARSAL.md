# Pinned ABI rehearsal: schedule, barrier, transfer, fire

Copy `owned_task_rehearsal_reference.calx` into `src/` of upstream
Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/owned_task_rehearsal_reference.calx -o /tmp/owned-task-rehearsal
/tmp/owned-task-rehearsal > /tmp/owned-task.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1TaskRehearsalTest > /tmp/owned-task.java.txt
diff -u /tmp/owned-task.calx.txt /tmp/owned-task.java.txt
```

The native executable calls the original generated `abi_v1.dispatch` for
90 (`task_schedule`) and 6 (`invocation_input`), and the actual pinned
`Scheduler.stage/accept/barrier/ready_for_play/take_for_play/drop_owner`.
A fixture-only HostV1 supplies a single synthetic player, projects the
player branch of the original ServiceHost owner and capture checks,
and emits the original task-handle bits. It is not the actual
ServiceHost, Loader, or a guest engine. The original loader's task
call-kind/target and session checks are represented by trusted test
code with inert owner facts, not by reading real connections or saves.

The Java byte-array ABI checks owner kind, token, arity, capture and
output ranges before a trusted regional loan can reserve a task. It
stages captures defensively, admits a task only after a successful
call and barrier, preserves one-shots in Configuration, then passes
the same captured bytes to a trusted test callback through ABI 6 when
the same session moves to a new region. Reconnecting with a new handle
drops old tasks; a late previous-session quit does not drop fresh ones.

This rehearsal is package-local and limited to one player, one plugin,
regional calls, and scheduling via ABI 90. It rejects valid nonplayer
owner types as outside the fixture, does not add task cancellation, and
does not loan scheduling during delivery callbacks. An ordinary Core
has no task service; the Wasm profile, server/loader, runtime listeners
and admission defaults are unchanged. It does not load a guest, bind a
player, dispatch an actual server task, or access storage or a network.
