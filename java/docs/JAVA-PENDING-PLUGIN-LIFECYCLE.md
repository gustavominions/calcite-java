# Process lifecycle and plugin movement audit

Reference native main 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
Current Java-port ordinary server source. These are unresolved
architecture/API dependencies, not completed functional ports.

- **#1756** a6e28cc0928b728630fb7a4db060aacc38a4fd1d, D2663:
  Native deep-sleep is off by default, configured idle delay 60s.
  Its normal stop drains saves and releases the world lease. A distinct
  supervisor/gate continues listening on the same port, serves cached
  server-list status, and starts another process only after old process
  exit and a login/console/signal wake (not status/health checks). Many
  operations keep server awake, and absent gate or incompatible service
  ports preclude sleep. Native server/sleep.calx, supervisor.calx,
  proxy.calx, doze.calx and doze.c implement the process lifecycle.
  Ordinary Java OnlineServer binds PreparedCohortListener in the server
  scope and closes it normally on stop; there is no persistent process
  gate, child lifecycle or status response ownership surviving exit.
  A JVM tick pause or idle stop would not implement D2663. No process
  auto-start, listener, sleep setting, or proxy behavior added.

- **#1802** 3554400de214d109ad60ed613dff36bdf498f84e:
  Native `player_move_by` (ID424, since ABI 1.24, region/server/live,
  world_write) moves by a finite same-world delta with relative
  position/angle/velocity. In host.calx `CoreHost.move_by/travel`,
  the live world/subject handle, phase, finite bounds, death/departure
  and teleport-event recursion checks precede ordered MoveBy or
  HandoffBy; requests projected through owner bindings and effects,
  not direct frame injection. Java `AuthoritativeMovement.teleportRelative`
  has actual relative packet/state calculations, but all ordinary
  PreparedWorldPlay teleport callers use absolute teleport. The
  nonzero-relative caller is a movement test. `CalciteV1Teleport`
  projects detached typed player_teleport proposals, not active live
  dispatch (actual CalciteV1Core switch goes from 31 to 33; ID32
  unimplemented). Catalog minor 1, ID424 absent. Existing velocity
  lease is not teleport or same-world travel. A new operation would
  require real scoped live travel hooks and event/barrier semantics.
  Do not repurpose velocity, widen permission/call scopes, or change
  absolute teleport semantics.

- **#1770** de776c8c7b9801d847473a6ffb8d4de0da23b142, CAL-3189:
  Exact diff is native test rig hot_restart.calx::journals_kept.
  Allows previously held journal IDs or the SHA256 hex names after
  reopening them following a failed process restart, still refuses
  new process's leftover unrelated journals. Native process hot
  adoption/frozen journal lifecycle absent in Java; ordinary journal
  durability and checkpoint tests separate; no altered retirement IDs.

- **#1771** 7c2b42fe1f6f11299bd6786be28c098529855704, CAL-3089, D2655:
  Native Windows holder (windows_holder.calx) stays as process
  launched from panel, coordinates child restart/exit, console and
  stop. Native Windows normal restart disconnects players; no native
  Unix same-socket adoption claim. Java's OnlineServer normal JVM
  stop is not that persistent process owner. No process launch,
  auto-update, or supervisor added.

- **#1801** d088dd20291efd9f2ebb2d8d19b4fc814d20580e, D2674:
  Native thread_clock, native_deadline and isolation use Windows
  scheduling reason samples to distinguish involuntary CPU waits
  from plug-in sleeps/blocks; stop diagnostic reports CPU time.
  Java optional Chicory GeneralWasmProfile.CALL_FUEL=10,000,000 and
  instruction decrement, no equivalent native OS-held-time clock or
  watchdog. Existing failure/fuel gates remain unchanged. Do not
  change limits, introduce arbitrary wall-time credits, or claim
  Windows native parity.

- **#1841** 633b51c46105119e994ad1600cc16f0618c633dc, D2683:
  Native strict trusted plug-ins session_op rule for affirmative
  minecraft.command permissions provider decisions; other decisions
  retain their own existing semantics. No Java permission/admission
  edits authorized in this slice; strict trust/provider wiring is a
  separate unresolved scope. Not counted as ported.

Existing regressions (3/3 passed with integrated current classes):
AuthoritativeMovementTest (relative movement, load/teleport/tick
ordering and collision checks); CalciteV1TeleportTest (typed proposal,
owner, observer, rollback, separate live-world resolution); and
ServerOwnerStopTest (ordinary owner stop). They prove building blocks
only, not API424/live plugin travel, deep sleep or hot restart.
No production modifications, benchmarking, or permission changes.
