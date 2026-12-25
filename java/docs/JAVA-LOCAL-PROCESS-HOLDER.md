# Native holder prerequisite, bounded local Java lifecycle

Native #1771 CAL-3089 / D2655
7c2b42fe1f6f11299bd6786be28c098529855704 at native tip
0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0. Native windows_holder.calx
keeps the launched process alive while a child owns its world; only
a clean child exit with a next-process request triggers another child.
Stop takes precedence; abnormal/crash exit is propagated on Windows.
Native may choose a different installed binary and integrates with
restart/transfer; Java does not implement those parts here.

## Actual wired Java prerequisite

- Explicit `--play-supervised` prefix is routed by ServerMain to a
  holder for the same Java application. Original `--play`, status-only
  entry and all other commands retain existing execution; no default
  process changes. Help identifies opt-in holder. Normal play arguments
  are passed verbatim to the child (no shell).
- The parent inherits console/stdio rather than reading it itself;
  launches only java.home/bin/java(.exe), current JVM arguments and
  classpath, fixed ServerMain application. It neither opens nor reads
  the world, listens on a game port, loads a plugin, selects an
  alternate binary from child data, nor downloads software.
- Each start has a fresh OS temporary control directory and random
  nonce. Private held-child entry checks direct living parent PID,
  valid control directory and exact owner token. Marker readers are
  bounded, regular/no-follow, creation is exclusive. This is private
  local coordination against stale/mismatched control files, **not**
  a security boundary against code already trusted with local OS
  execution. Neither network clients nor plugin ABI obtain it.
- Private ChildControl.requestRestart() sets a local cooperative
  stop flag. OnlineServer's existing continuePlaying boundary
  observes the control without polling filesystem in the tick.
  The held-child wrapper writes a fresh restart marker only after
  successful return from the actual resource scope. Parent waits
  for full process exit; accepts only exact marker and exit code 0.
  No restart request on an ordinary clean stop; failed/nonzero
  exit is propagated. An operator stop on the parent wins over
  pending restart. Parent stop writes private cooperative marker,
  child watches (outside tick), also notices a dead parent; wait is
  bounded, no forced child kill. No crash retry policy added.
- There is deliberately no public/new game command or plugin API
  for requesting restart. The reusable private owner capability
  is the first stage. Full native trigger routing, sanitizing/re-
  selecting startup-only creation/record arguments, Windows console/
  process supervision semantics and actual transfer/adoption remain
  future work. The native Windows holder is enabled by its config;
  this scoped Java prerequisite is explicitly opt-in. No claim of
  native Windows OS proof, deep sleep, socket handoff, process
  upgrade/rollback, or automatic crash-guard parity.

## Physical isolated test

LocalServerHolderTest uses the exact production holder and child
control wrapper, with only test-class main selected (package-private
constructor injection, no CLI-controlled application). Real child
JVMs run actual TCP loopback PreparedCohortService, authentic saved
world metadata lease and StockClockSave.flush owner; no real clients,
no bypass/auth changes; native-generated verified registry snapshot
required. Parent tests:

1. Actual production ServerMain --play-supervised invalid option
   invokes child and returns exact exit2.
2. Explicit private request from first fixture owning tick stops it
   normally, child flushes game time12346 and exits; different second
   JVM verifies former process dead, reacquires world and reads that
   time, flushes12347. No concurrent world owner. Parent cold reopen
   verifies final time; distinct child PIDs and exact starts.
3. Ordinary clean stop saves once, exits0 with no restart.
4. Requested restart followed by result7 saves once but must not
   restart, preserves 7.
5. Actual abrupt fixture child halt13 after requesting restart and
   before closure: no restart marker or second start, exact original
   level.dat bytes preserved, OS releases world session lease and can
   reopen; exit13 propagated. This is a disposable local test only.
6. Parent stop after restart requested and actual stop callback
   held: real lock still refuses another open, parent cooperative
   marker allows callback and real metadata flush, second start
   prevented, exact old backup and reopen. No forced kill.

All five isolated world scenarios and production invalid-option path
passed twice on Linux after final race guard change. Five targeted
suites PASS: LocalServerHolderTest, ServerMainTest (real stock
status/ping TCP, fail-closed login and finite tick stop), ServerOwnerStopTest,
OnlineConnectionSettingsTest, OnlinePluginLifecycleTest. Source/patch
compiles against current integrated Java classes. Actual holder test
uses local verified native registry SHA256
23269e4e495411686293e79d9365b9b39c0846f425fd1a3cd8384aaf42232dd1.
Complete production stock assets not present (recipe TSVs missing);
no ordinary real Minecraft client playability, Windows execution,
native sleep gate, or throughput claim. No user's running server was
launched or modified.

Patch local-holder-prerequisite.patch SHA256
d45392ecf187f9c7b01d7002bf6cd2aef2a7c6d74f68642dbfd280bae6e5874b;
git apply --check passed. Logs final-test.log and regression.log.
