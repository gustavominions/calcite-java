# Trusted Wasm call start, raw-clock subset (CAL-3233 / #1819)

Native source `2f7f99bddbbd0618fd6fdc8001e60fa34c10bb6a`:
`src/plugin/loader.calx::invoke_backend` passes `start.wall` to
`WasmLimits.began_ns` when the call guard's clock is the store's clock;
`src/plugin/wasm.calx::WasmInstance.arm` then uses that single start rather
than another reading, and resets it after the invocation. The native test
`src/test/plugin_wasm.calx::begun_before` distinguishes a fresh store start
from an already aged guard. The call clock is scheduler-wait adjusted on
supported Linux/Windows owners; its explicit fallback is ordinary monotonic
time (`src/plugin/thread_clock.calx`). The default ordinary 10ms budget's
wall backstop is `max(4 * limit, 50ms)`; load and unload use 5000ms, hence
20s wall room. Neither the native service, held-tick, translation-frame,
worldgen, custom clock, CPU nor scheduler-wait budgets are implemented by
this raw-clock subset.

The existing Java guarded `CalciteV1PluginRuntime.execute` and
`CalciteV1EndpointSession` owner paths (including the existing read-only
suggestion call) record one host monotonic start before the service loans.
The live invocation core permits the host to bind it once and permits the
host backend to read it on the owner thread. Close clears it. No guest ABI,
capability, trust, recipient, registration or permission changes expose the
clock. The existing optional Chicory `module`/general endpoint is still
fuel-only by default. A package-private `rawTimedModule` is an explicit
internal trusted ordinary-call candidate; it is not selected from any live
configuration or guest input. It bounds ordinary global/region call kinds
0..2, and load/unload, using the native default-budget raw backstop, with
exactly the existing 10,000,000-instruction fuel ceiling and no added grant.
It checks time before entering the guest, every 1024 interpreter
instructions, before/after a host import and before returning status. The
stored invocation start and limit clear on success/failure. An ordinary
host import that blocks cannot be interrupted here: this is cooperative
checking, not native epoch interruption or a general sandbox/time guarantee.

## Actual trusted guest witness

`ChicoryCallStartFixture` runs the existing checked-in `echo.hex` actual
Wasm bytes (SHA-256
`9d5344fd6ac9436267ad209a3047139baec0372c72d14df665e7ef5b1b8fc5b4`),
through the actual admitted `CalciteV1PluginRuntime` and Chicory 1.7.5
interpreter, with the same trust, feature bits and requested grants. A
host-owned test wrapper parks for at least 100ms **between** guard start
and entry to the existing guest backend on one call. No guest changes its
clock, limits or trust. The fuel-only default returns the same echo and log;
the raw-timed candidate stops that aged turn before guest entry with the
existing owner fault result (-19), no guest output/log. Two ordinary fresh
candidate turns produce byte-identical echo output/logs, including the turn
after the fault; the earlier clock is no longer readable from its retired
core. The direct endpoint owner fixture separately checks load, two calls,
unload, refused rebind and post-retirement reads.

The actual optional `ChicoryEndpointTest` suite (ABI, hotbar, chunk scopes,
particles, food/XP, heal/damage, projectiles, velocity, sounds, titles,
settings, books, inventories, entity NBT, etc.), core, endpoint session and
pinned text fixture pass. The specific aged-turn test was repeated across
fresh JVMs. `PluginHostTest`'s unrelated dynamically compiled Java fixture
could not start in this JDK installation (`--release 21 not supported`),
identically on the baseline and candidate; it is not counted as passed.

The native held-back clock, CPU-time accounting, wait exclusion, service
clock gates, epoch/watchdog timing and differently configured budgets still
need their actual owners. This is a partial raw-clock call-start port, not a
claim of upstream isolation parity, wall-clock guarantees for the ordinary
Java plugin backend, or a performance improvement.
