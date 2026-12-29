# CAL-1044 / CAL-2928 — drain what was handed, not the faulting world

The native crash keeper's `Keep.Flusher` / `Flush.ask` waits for what
the writer already received, deliberately not another snapshot of
the world at the panic. The prior exact local supervised Java
function-recovery route used ordinary clean close after a terminal
function fault. That close could persist new mutable clocks,
scheduled events, entity rows and tick queues which the fault left
behind.

The existing opt-in route now selects a handed-write-only cut only
for its exact ordinary no-rescue, exclusive stock owner with no
player reservation, existing peer or private/dynamic realm. Selected
plain local function bodies/tags are the only additional pack data;
filters, other resources, active/paused PREGEN, command read phases,
busy simulation, replay and provider/guest owners do not join it.
The existing listener-idle admission fence remains required. A
known unchecked function source digest still has to match the
current catalogue. Generic close and other recovery modes retain
their previous behavior.

The admitted terminal-fault cut first revokes detached work's
permits and stops launches on all already-owned dimensions, before
stop callbacks. It does not wait on a saved-world monitor held by a
slow writer. The actual accepted grouped region pass keeps only its
existing immutable receipt permits until its physical source CAS
and worker acknowledgement. The existing metadata lane drains its
sealed checkpoint, including an interrupted waiter, and all already
launched workers finish before the lease can close. A stale/refused
accepted write cannot be retried by recapturing a fault-mutated body
and cannot acknowledge recovery. After the workers settle, the
local owner detaches in-memory views/queues without ordinary
FULL-exit callbacks, another terrain or entity save, scheduled-data
capture, clock checkpoint, or new file write. Previously durable
files are untouched except for the real already handed writer.
Only a successful exact drain can persist the existing source-specific
function hold; the supervisor can start one cold child as before.

The pinned native fixture `stock_prepared_function_fault_fixture.calx`
uses the real native Saver, ScheduledEvents, `Kept.hear(Keep.Flusher)`
and `Flush.ask`. It hands time 7 and an accepted event, then changes
only the local queue. Its held writer flushes exactly time 7 and
accepted, no fault-only event. Reference TSV SHA-256 19656761c25d91ead3e0c632eedcd138f73b40c58fbd8ad49175a0ea2aa7e07e.
The real Java factory fixture holds the actual metadata executor,
mutates live time to 8 and scheduled events through the real exact
function dispatcher, and checks the same time 7/event after cold
reopen. A second run interrupts the waiter and verifies the existing
exclusive lease remains held until the accepted write. An external
change of the physical backup refuses the staged metadata, never
publishes a function hold, never retries the faulting state, and
preserves the current primary/foreign backup plus accepted schedule.
A separate two-column physical Anvil test holds an actual grouped
region pass: accepted ages 11/21 are durable, later live 13/22 are
not; external source drift refuses both without a new save, with
exact cold reopen. The actual supervised multi-process function
recovery test now also checks the earlier accepted scheduled event
after restarting the child. The original ordinary close path fails
the physical check "fault-mutated schedule was recaptured".

This is the contained already-authorized function fault drain,
not a generic panic/signal handler, a dynamic-world saver registry,
or a new arbitrary execution path. Native crash keeper's 7-second
deadline and process termination, native hot/reloaded world saver
registration/forget, provider/recovery-journal, and other crash
modes remain outside. Java intentionally retains the world lease
until accepted writes actually finish rather than releasing it
under an I/O worker.
