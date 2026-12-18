# Pinned task lifetime at player-session changes and plugin stop

Copy `task_invalidation_reference.calx` into `src/` of upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/task_invalidation_reference.calx -o /tmp/task-invalidation
/tmp/task-invalidation > /tmp/task-invalidation.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1TaskInvalidationTest > /tmp/task-invalidation.java.txt
diff -u /tmp/task-invalidation.calx.txt /tmp/task-invalidation.java.txt
```

The native fixture uses actual `plugin.services.Scheduler` reservation,
provisional cancellation, `drop_owner`, `drop_plugin`, and a barrier on a
copy to inspect surviving rows. Both committed and accepted provisional
tasks are present. It preserves tasks on a transfer with the same session
handle, but removes the old player's tasks on a reconnect with a new
handle for the same UUID. An old handle's late quit cannot drop
replacement tasks; a matching quit can. Stopping a plugin removes its
tasks across the tested owners, leaving other plugins' tasks.

The identity facts are a source-derived projection of the pinned
`loader.calx` functions `publish_services` and `finish_quit`. A closing
owner can be retained until its matching quit; a carried Configuration
session only becomes playable on its matching handle. The native
fixture does not load the actual Loader. To test scheduler lifetime
only, Java reports sets of ended/began owners; repeated end decisions
are idempotent for removal of scheduler rows. No ordering of session
file or other loader effects is claimed. The implementation neither
reads live sessions nor changes them, and does not run a callback or
stop a plugin.
