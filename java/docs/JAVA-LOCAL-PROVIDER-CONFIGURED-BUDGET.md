# Configured trusted local storage call budget (D2669)

The native source is `src/server/config.calx` (operator
`plugin-worldgen-budget-ms`, default 500 and clamped 1–60000;
`plugin-fault-window-seconds`, default 60 and clamped 1–86400),
`src/plugin/storage_instance.calx` (`CALL_CLOCK_NS`, `RECOVERY_CALL_MS`,
`ProviderInstance.call`) and `src/plugin/isolation.calx`
(`BACKSTOP_BUDGETS`, `BACKSTOP_MIN_NS`, `Guard.wall_ns`,
`FaultWindow.expire`). Storage uses the Worldgen budget, which is never
a hold-tick budget.

The existing already-trusted Java SPI host now reads the operator's
actual `calcite.properties` global storage CPU budget and fault
window at construction. The default remains 500 ms / 60 s. Existing
custom host constructors retain their explicitly supplied fault window
and default storage CPU budget. The host's explicit constructor also
accepts an immutable per-ID budget overriding the global value only
for an already operator-trusted ID (native override range 1–600000,
`capabilities.calx`). This is deliberately a narrower host API, not a
port of the native capability-grant TOML parser or per-plugin fault
limit. Metadata, guest calls and a newly claimed storage format cannot
change it. The existing host fault limit, callback budget, trust,
storage binding, typed record/revision, journal and lease checks remain.

- Healthy ordinary: raw CPU is the operator budget; raw wall is
  max(10 s, 4×CPU, 50 ms).
- Recent fault: the same raw CPU, max(4×CPU, 50 ms) wall. The storage
  window expires at the native exact end; other callback fault
  counting keeps its existing boundary.
- Cold recovery: CPU=max(configured, 30 s), wall=4×CPU.
- The actual platform worker still measures raw CPU and wall, cooperatively
  interrupts, and retains the current lease until the actual call and
  release complete. No unsafe forced stop or early successful receipt.

## Physical evidence

`LocalProviderBudgetFormulaTest`: 72 source-derived integer CPU and
wall words, including 1/12/13 ms minimum-wall boundary, 2499/2500/2501
ms healthy crossover, 30000/30001 recovery crossover, native global
and explicit override maxima. Invalid/missing configuration defaults
and both bounds.

`ManagedProviderBudgetProfileTest`: real loaded trusted local SPI
JAR, existing pinned exclusive world and physical POI revision writes.
Global CPU 100 ms, operator fault window 2 s. Healthy 650 ms disk wait
survives; measured CPU fault 103.448 ms on a 250 ms actual busy
callback; durable named journal retained then same physical recovery
succeeds under native 30 s floor. Recent-fault wall backstop 400 ms;
measured 558.416 ms including ignored interruption and late actual
physical publication, exact already-durable recovery skips rather
than rewrites it. After actual configured expiry, healthy 650 ms wait
succeeds again. An operator-trusted 250 ms override allows an actual
180 ms CPU callback; unknown ID override fails before host-directory
creation. All five exact typed physical rows cold and journal retired
after each definitive recovery.

Revision #1805 remains partial globally: no native grant-file parser,
forced Wasm interruption, live plugin worlds or guest provider
admission is claimed.
