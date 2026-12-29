# retained global tasks at the shared tick budget

The existing trusted opt-in raw-clock cohort now makes the native
`loader.fire` / `scheduler.put_back` distinction from
`src/plugin/loader.calx` and `src/plugin/services.calx`. The global
task owner consults the **current** module's existing hard tick meter
before taking an eligible callback. A skip before entry retains a
one-shot, unchanged at its original due/order with its original
captures and handle. A repeat advances (as native `take_due` does)
to the next period from this tick, without catch-up. Neither produces
a false callback result or fault for a task that never entered. Work
from a different eligible module still proceeds. Task ordering and
cancellation are consulted for each live ID; no eager dequeue.

A callback that actually entered and returned or exceeded the budget is
not postponed. Its current transaction settles or rolls back through the
existing service owner. No guest API, clock/deadline, instruction fuel,
capability, authority or scope has changed.

`CalciteV1SharedTaskBudgetTest` exercises the real cohort callback and
ABI task/message service with three admitted trusted host modules and a
deterministic native-style clock. In eight ticks a message consumes exactly
10 ms and defers four one-shots, advancing a repeat. The independent module
runs its task. An old handle cancels a deferred one-shot; another callback
uses exactly 10 ms and leaves the remaining old work pending. One entered
callback then exceeds the limit at 10.5 ms, fails with no published
schedule/cancel changes and is never replayed. The original due order,
immutable captures, later new task and repeat periods are all checked.
The unmodified Java revision loses all four one-shots at the first cut.
This is a focused actual trusted Java backend gate; native CPU/held clocks,
regional/offline tasks and a Wasm-specific fixture are not claimed.
