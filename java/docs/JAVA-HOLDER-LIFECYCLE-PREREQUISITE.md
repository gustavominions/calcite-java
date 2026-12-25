# Native deep-sleep gate: actual local process prerequisite

Native #1756 a6e28cc0928b728630fb7a4db060aacc38a4fd1d, D2663,
against 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
This slice is not deep sleep.

## Source audit

Native src/server/sleep.calx defines generation's sleeping/asleep
completion and monotonic EmptyClock (off for nonpositive delay). D2663
and src/server/supervisor.calx sleep/sleep_on/doze/wake require a
persistent gate that retains the existing port and pending joins
while the world process is gone. On Linux native can further reduce
the supervisor to a doze loop and remap the process on wake; this is
not the ordinary restart holder. Native sleeps only once the normal
owner stopped, all relevant saves/locks closed and clean process
exit observed; separate pre-stop sleeping and post-close asleep
messages distinguish a failure during shutdown from completed sleep.

Java PreparedCohortListener.bind creates and owns its own
ServerSocket, binds it in the child, and stopAccepting/close closes
that listener. OnlineServer's resource scope owns this listener
alongside its world lease. Current LocalServerHolder keeps only
process lifetime and private local marker ownership, not the game
socket. Starting after stop can bind again but cannot preserve
same-port availability or a waiting client while no child exists.
Ordinary Java ProcessBuilder provides no cross-platform live
ServerSocket handoff in this architecture. A second independent
listener, port-reuse shortcut or unverified proxy would not be
the source contract. No listener, network exposure, protocol
interception, credential/permission change, or wake classifier was
added here.

## Real prerequisite consumed by existing holder

LocalHolderLifecycle now owns the actual process-generation state
transitions used by LocalServerHolder:

READY -> STARTING (unique permit) -> RUNNING (exact Process identity).
A parent stop sets DRAINING while a launch/child is active, or EXITED
when between children. A start failure terminates the generation.
The holder's real waitFor is followed by verification that the exact
current Process is not alive and exitValue is available. Only valid
clean restart completion authorizes READY for the next generation;
ordinary stop, stop interlock, nonzero exit and invalid completion
terminate. An unsupported sleep completion fails closed with status1:
there is no parked/timed state or public setting/marker for sleep.
Stale duplicate completion or another still-live process cannot grant
a start permit. Stop before the next launch wins. Existing clean
restart marker validation, console owner, cleanup, stdin/stdout/
stderr inheritance and prior return codes are preserved. No next
executable can be selected by completion data.

This tightens the boundary on which eventual sleep/park admission
must depend; it is not a dummy parked state advertised as a feature.
Actual process identity is checked, rather than passing a boolean
"child exited" supplied by an outside caller.

## Exact next handoff dependencies (design, not implemented)

1. Introduce a genuinely verified persistent gate owner with
   exclusive game listener lifetime before child admission. Its
   generation-qualified lease must be available before allowing
   deep-sleep; Java current architecture has no such lease. An
   explicit, separately reviewed cross-process ownership adapter
   would need the same listener identity, bounded pending connection
   lifetime and same verified ordinary login/transfer behavior.
   No fallback listener that changes exposed port, identity or auth.
2. Only when gate readiness is independently confirmed, and deep
   sleep explicitly enabled, add native monotonic empty eligibility
   (configured default60 seconds, off by default). Players/joining,
   pregeneration/sprint/profile, restart/download/update and
   incompatible service listeners prevent sleeping as D2663
   specifies. Existing recorder/startup-only paths also need closure
   before enabling Java sleep; do not infer an empty world from tick
   budget or player map size alone.
3. Add generation-qualified DRAINING_SLEEP announced by trusted
   child owner before its ordinary stop. Gate remains owned/ready;
   child retains world lease until real saves close. A new authorized
   wake intent while draining is retained and coalesced but never
   spawns another process yet. Stop cancels any wake/restart.
4. Accept an asleep completion (including last validated status
   snapshot) only for matching generation and previously offered
   sleep, with intact gate lease and verified clean process exit.
   If child fails or remains alive, do not claim PARKED or start a
   second writer. Current lifecycle deliberately fails unavailable
   sleeps; native crash supervisor rules are separate future work.
5. PARKED has no world process, only the actual persistent gate
   lease and immutable last status. No active plugin callback or
   player admission. Ordinary status/health/idle connections do
   not wake. Only supported join intent or approved local console/
   signal wakes under native semantics; actual login remains the
   existing verifier's work after child ready. Wake starts exactly
   one new generation, only after exit proof; release queued ingress
   only after readiness, with existing bounds. Final operator stop
   closes the gate and cancels wake. Any gate loss fails closed,
   rather than claiming continuous port ownership.

## Verification

New LocalHolderLifecycleTest uses real disposable JVM children
waiting on stdin or returning a known status, not mocked Process
objects. Tests duplicate start, forged/stale start identity,
premature exit while child alive, stale completion after later
generation, actual restart permission and stop between generations,
stop during launch, parent stop while live, clean ordinary exit,
nonzero with request, invalid marker completion, unavailable sleep
and failed launch permit. All pass.

6/6 fresh targeted suites passed: LocalHolderLifecycleTest,
LocalServerHolderTest, HeldConsoleRestartTest, ServerMainTest,
ServerOwnerStopTest and OnlinePluginLifecycleTest. The latter two
holder tests run actual isolated world/metadata leases and real
verified-registry TCP listener fixture (no players), clean
distinct PID restart/cancel, one-shot/EOF and crash refusal.
Current ServerMain/OnlineServer and recently changed scoreboard
source dependencies were freshly compiled for these results rather
than relying on stale compiled entrypoint. Logs
verified-regression.log, repeated final-state.log. Full stock
play assets absent; Linux fixture only; no performance, official
client, native Windows, persistent gate or sleep claim.

Patch holder-lifecycle.patch SHA256
da59c6194adc0c29f2365348af27532632ff46e63045c27e7564ba3021946f07,
git apply --check against current integrated holder passed.
