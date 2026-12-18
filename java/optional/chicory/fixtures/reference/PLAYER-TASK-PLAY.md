# Pinned player task readiness across Configuration and Play

Copy `player_task_play_reference.calx` into `src/` of upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`:

```sh
calx build --release src/player_task_play_reference.calx -o /tmp/player-task-play
/tmp/player-task-play > /tmp/player-task-play.calx.txt
# From the assembled Java checkout after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1PlayerTaskReadinessTest > /tmp/player-task-play.java.txt
diff -u /tmp/player-task-play.calx.txt /tmp/player-task-play.java.txt
```

The native fixture runs the actual `plugin.services.Scheduler`
`ready_for_play` and `take_for_play` over committed global/player tasks
and synthetic UUIDs in Configuration. It checks that a paused one-shot
stays due, a repeat advances from the observed tick rather than catching
up, and a fresh check suppresses delivery if the player entered
Configuration after readiness. Mixed scopes retain original due and
submission order. Unsigned callback IDs are preserved. The Java-only
checks exercise immutable snapshots and unsigned repeat-period arithmetic.

This is the **committed, uncancelled** global/player subset, not a
scheduler implementation for all owner types. Java reads supplied facts
and returns a new snapshot and inert readiness or firing descriptions.
It does not read a live session or player, bind an owner, handle regional
cancellations, run a task, access its captured payload, or change the
server's phase. Not connected to plugin loading or runtime defaults.
