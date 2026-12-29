# Measured raw-clock fault wording (CAL-2801 / #1759, CAL-3233 / #1819)

`4f7568e30ac8eba02ee6574a13f97d6ffed5689b`,
`src/plugin/isolation.calx::Guard.stopped_words` uses the actual CPU and
wall durations, separately, to say which native limit was reached. The
existing optional internal trusted raw-clock candidate can now report those
source words from its own real host guard. The trusted backend requests
CPU diagnostics explicitly through its Java host module marker; that marker
is not a guest ABI feature or grant. The existing ordinary Java backend and
straight-line profile do not request CPU measurements and acquire no new
deadline. The marker is read once on trusted module construction.

The actual shared runtime guard records the already-existing raw monotonic
start and, **only** for that opted-in backend, asks JDK `ThreadMXBean` for
this thread's CPU time before opening its normal service loans. The CPU
clock is never enabled globally by this code. If sampling is unavailable,
disabled, or cannot produce a consistent delta, the existing generic wall
refusal remains; no invented CPU number. Both start values are invocation
scoped and expire at close. The raw candidate still checks exactly the same
50ms ordinary, 20s load/unload wall backstops and unchanged instruction
ceiling. When a wall check stops a call, it samples CPU again and formats
the measured ordinary raw-clock amounts using the native default-budget
`stopped_words` branches with six decimal places and locale-independent
decimals. There is no new CPU deadline, scheduler-wait adjustment, service
or held-tick authority, fuel-ms ratio, epoch/watchdog, or crash-report owner.

`ChicoryCallStartFixture` compares the unchanged default, measured raw
candidate, and unmeasured raw candidate on the actual already-pinned echo
Wasm binary through the existing trusted plugin runtime. The test delays
one host turn at least 100ms before guest entry. On the recorded JVM runs,
three actual measured stopped turns reported:

- `100.183096 ms on the wall clock / 50 ms, 0.116152 ms on the CPU`
- `100.225110 ms on the wall clock / 50 ms, 0.156563 ms on the CPU`
- `100.185043 ms on the wall clock / 50 ms, 0.122532 ms on the CPU`

The real owner fault log receives the same reason. The test also checks
both reported durations against its host guard/before-store samples;
three fixed source formatting vectors cover CPU, wall and exact backstop
boundary wording. Default CPU anchors are absent; forced unmeasured
candidate still faults the aged turn with the generic wall reason and no
CPU words, without changing VM settings. Both candidates produce identical
fresh echo output/logs, including after the fault, and no aged-turn guest
output/log. Stale CPU/start access is refused after close. The complete
optional ChicoryEndpointTest actual guest suite, direct core/session,
trusted error words, pinned text and previous root engine-trap regressions
pass. No performance claim and no full native isolation/diagnostic parity
is made.

## shared callback settlement

The actual admitted cohort now applies the native `Guard.settle` verdict
order at its existing raw shared meter: if a callback returned a negative
status **and** exceeded the tick budget, the measured budget fault takes
precedence. The module's callback result is observed once, after the
meter, before the existing service transactions settle. Previously the
negative return was reported before the clock settled, and an overrun
with that negative return was misclassified. A skipped invocation still
produces no entered callback fault; an entered failure still rolls back.
The exact 10 ms boundary, hard wall limit, instruction fuel, grant gates,
engine-trap retirement, and default ordinary backend are unchanged.

`CalciteV1BudgetFaultSettlementTest` drives actual trusted cohort
callbacks through the existing service loans and controlled clock. It
checks under-limit negative returns, exactly-at-limit negative returns,
positive and negative overruns, five distinct entered faults with exactly
five diagnostic lines, rollback of staged task/output, a successful
callback after four faults, and actual retirement after the fifth. A
second ordinary trusted plugin remains unmetered. The old Java source
classifies both overrun-plus-negative cases as the backend return instead.
This is a raw trusted host diagnostic gate, not proof of native CPU/held
time or optional interpreter deadline parity.
