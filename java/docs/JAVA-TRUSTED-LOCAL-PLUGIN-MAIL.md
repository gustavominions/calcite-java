# Trusted local JVM plugin mail

Native #1798 source at 0a957126:
`src/plugin/loader.calx::new_tick,deliver,out_of_time,hold,global_services`
(blob 91dab2e6e579ca19848445a49e906f3db79df81f),
`src/plugin/isolation.calx::new_tick,tick_below_percent,budget_ms,call_limits`
(4b076bd7268fca39fb4830a5e9fd0b315d2b2fb2) and
`src/plugin/services.calx::MAX_RETAINED,MAX_BEHIND,MAX_RETAINED_BYTES,MAX_BEHIND_BYTES`
(a4d53b4973871ce6db242143a5220335f68e079b).

The existing trusted Java `PluginHost` has an internal owner-directed
global mailbox. Only trusted host code may submit a message outside
callbacks; the ordinary JVM plugin API remains unchanged and its
normal classloader does not expose the host. A recipient must already
be installed and enabled, with exactly one committed NORMAL
`calcite:local_plugin_message` events registration. The immutable event
has the original u32 little-endian channel and copied payload. It is
never a broadcast, client packet, region/player callback, or guest ABI
message. The startup writer may hand over at the first tick; thereafter
outstanding receipts belong to one tick owner, and foreign submissions
or tick takeover cannot drain them. Unload/disable removes queued mail
for that exact plugin generation.

The existing global start phase runs mail after tick_start and before
due global tasks, older deferred receipts before fresh FIFO, using one
bounded batch cut. The actual JVM callback's existing monotonic
advisory time budget is also the local mail tick budget. Previously
spent time in that start phase counts. The first allowed mail can run
near the budget; after that, defer at 90% without executing or counting
a fault. If a plugin was behind at the start of a tick whose deferred
mail took at least half the count/byte limit, that plugin no longer gets
the 90% grace. A handler that returns past its actual remaining budget
still faults and its staged writes are not committed. Exhausted budget
defers before entry. The oldest 1024 deferred entries / 8 MiB survive,
and excess entries are counted with one warning until the queue drains.
The host-only fresh queue is independently limited to 2048 / 16 MiB,
and its event payload is bounded to the existing event limit less the
channel field. These are conservative local bounds, not a newly
admitted guest Post implementation.

`PluginLocalMailTest` loads four actual isolated ServiceLoader JARs
using the existing trust and events/persistence admission. The native
set-clock cases are reproduced in the actual JVM callback owner with a
deterministic monotonic fixture clock: 300 × 130 µs outputs
70/70/70/70/20 with zero faults, 9.5 ms calls once per tick, a slow
10.5 ms call faults, actual tick_start exhausts time and defers, old
messages remain in order, count/byte backlog grace is suspended and
restored, 1024/8 MiB retention and single overflow warning, immutable
payload, no broadcast, fault rollback, unload/reload generation and
single-writer controls. The default real monotonic callback path also
runs through the existing `PluginCohortCallbacks.beforeTick` startup
owner handoff. The existing PluginHostTest lifecycle, transactional
events/tasks/data, dependencies and ABI gates pass; on the current
patched JDK its disposable fixture compilation alone requires
-source 21 -target 21 instead of --release 21 (missing ct.sym).

This is partial source evidence. No new plugin capability, guest
message_send/message_send_plugin binding, native/Wasm callback, region
or offline mail, external messaging, hot restart or replay is enabled.
The JVM clock remains advisory and does not implement the native
CPU/held-back time exclusion or forcibly stop a running trusted Java
callback. The preexisting ordinary callback/task budget policy is not
relaxed or replaced; no native full-server or throughput claim.
