# CAL-3089 next bounded stage: local held-child console

Reference native #1771/D2655,
7c2b42fe1f6f11299bd6786be28c098529855704, native tip
0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0. Native Windows holder
never reads the console; the active child owns input and can request
its clean restart, a stop requested while it saves takes priority.

Java ordinary server previously had no local stdin command reader.
This stage connects the previously private LocalServerHolder
prerequisite to a deliberately narrow actual operator input owner.

- Only `--play-supervised` held child calls openConsole(System.in).
  Direct --play, status-only server and other commands retain their
  old behavior. Parent still inherits IO and never reads stdin.
- Console reader is a daemon local thread with fixed 64-byte
  line buffer. Only explicitly completed, trimmed ASCII `stop`
  or `restart` commands are accepted, CRLF works. Overlong or
  unsupported input ignored with bounded diagnostics; incomplete
  EOF is ignored. No general Minecraft command dispatcher, guest
  plugin capability, network route, remote execution or shell.
- Restart intent is handed off to OnlineServer's existing actual
  continuePlaying boundary. The private capability is only set
  after that boundary; no forced process exit, no early world
  restart while startup has not reached a real tick. A stop can
  be accepted while startup/save is in progress and wins over
  restart. One-shot parsed creation and recording options
  (createSeed/createFlatSeed/recordReplay) prohibit restart
  because the same argument set cannot safely reopen those paths;
  print clear refusal, continue until explicit stop.
- Stop publishes existing local interlock; if restart marker
  already exists, parent still refuses a new child after seeing
  stop. Control completion/close synchronizes with stop publication;
  an interlock write failure fails closed via nonzero child exit
  even if an earlier restart marker exists. No forced kill.
- Child still writes restart request only after complete successful
  server resource close; parent waits for old process exit, no
  concurrent world lease owners, then starts same local installed
  application/JVM/classpath/args. Console reader ends with child
  process. No alternative executable, updates, automatic crash
  restart or changes to grants/authentication.
- This is not native general console dispatch, remote restart
  command, recording-aware or initial-creation restart continuation,
  native Windows process-group signal proof or deep sleep. The
  minimal console does not claim reliable buffering of commands
  typed between processes; subsequent commands after the new
  owner appears are demonstrated.

## Actual process and save witness

HeldConsoleRestartTest drives a real pipe from outer test process to
holder (does not read), inherited by actual separate child JVMs.
Children run actual loopback PreparedCohortService, physical
SavedWorldStart lease and StockClockSave.flush with verified native
registry snapshot, no real clients or authentication bypasses. The
fixture uses same ChildControl console/owner boundary as OnlineServer.
It is not a full production stock launch; local recipe TSV assets
required by OnlineServer are not present.

- Restart case: overlong string with restart suffix and unknown
  command do not trigger; actual CRLF restart after readiness does.
  First PID exits and time12346 published before distinct second
  process enters. A later stop is read by second child, time12347
  publishes. 2 distinct JVMs, holder exit0, real cold reopen.
- One-shot restart-disabled fixture: refusal observed, same child
  stays alive and stops normally; one JVM, time12346, exit0.
  Production guard wired to parsed Options, not a public flag.
- Cancel case: restart accepted then actual stopped callback held
  before world close. Competing world open refused, original
  level.dat exact while blocked. Send stop through same actual
  stdin, save proceeds, holder does not restart. One JVM,
  exact original level.dat_old, time12346, exit0/reopen.
- Incomplete EOF: send "restart" without LF and close pipe.
  Independently bounded fixture tick limit stops normally;
  one JVM, time12346, exit0. No request inferred from incomplete line.

Final test stdout includes these four distinct process counts and
reopened times in final-test.log. 6/6 targeted suites PASS:
HeldConsoleRestartTest, prior LocalServerHolderTest (clean restart,
real child crash, nonzero and private stop), ServerMainTest real
TCP status/ping, ServerOwnerStopTest, OnlineConnectionSettingsTest,
OnlinePluginLifecycleTest. Linux VM only. No actual user server
started/modified, no performance or official client claim.

Patch held-console.patch SHA256
e0d34a55e52824ad7acb5c2aee8a7a0c15eb663190024244e60458bfaea83d43,
git apply --check passed against local integrated prior holder.
Next native #1756 requires a persistent gate holding game port
and cached status across world process exit, with explicit wake
classification and lifecycle blockers. Not simulated here.
