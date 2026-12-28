# local ABI 1.1 guest messages

The existing operator-admitted cohort guest owner now routes `message_send` (92,
global instance, key/flags zero) and `message_send_plugin` (93, existing messaging
grant bit 5 only). The native ABI version and feature mask remain unchanged.
Neither networking nor a new default grant is introduced. A recipient's ordinary
global `on_call` receives kind 3, the unsigned channel as target and the exact
payload as input. The dispatch gate still checks scope and grant before copying.
A failed or trapped call cannot publish a queued post. Unknown recipients are
refused, retired senders and recipients are skipped, and callback-generated mail
is not reentrant.

The existing endpoint's 64 KiB input limit is retained rather than advertising
native 1 MiB payload support. The fresh queue admits at most 2048 messages and
16 MiB; retained mail is bounded by the native 1024 messages and 8 MiB, oldest
first. Before the next ordinary global tick, retained messages go first and new
posts follow in stable admitted-plugin order, then send order. The recipient's
mail-phase wall time is observed at a 9 ms soft cutoff; ordinary runtime per-call
fuel and all existing fault behavior remain unchanged. This is a bounded
mail-phase analogue, not native whole-tick CPU/held-time accounting, crowded
backpressure fault escalation, regional/offline mail, or load/unload delivery.

The optional `calcite.plugin.ChicoryGlobalGuestPostFixture` uses actual local
Chicory guests. One has the explicit messaging grant and emits 300 distinct
posts; another is denied but can send its own global instance a zero-length
message. An unsuccessful following callback discards its staged send. The
recipient receives precise raw channel and copied payload in sender order.
Native controlled 130 µs mail costs split deliveries 70/70/70/70/20, with all
300 messages delivered exactly once. The controlled clock applies only to the
mail cutoff, never the guest runtime's own fuel or authorization.
