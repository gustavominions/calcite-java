# local ABI 1.1 guest messages

The existing operator-admitted cohort guest owner now routes `message_send` (92,
global instance, key/flags zero, or a current player, held nonplayer resident or held FULL chunk from an admitted region callback) and `message_send_plugin` (93, existing messaging
grant bit 5 only). The native ABI version and feature mask remain unchanged.
Neither external networking nor a new default grant is introduced. The already
admitted local NET callback can stage a self-global post using its existing scope. A recipient's ordinary
global `on_call` receives kind 3, the unsigned channel as target and the exact
payload as input. For player messages the existing cohort directory must know
the source handle during the REGION callback. Its same incarnation is resolved
again at the end-of-peer-turn barrier after departures/reconnections and world
changes, and the ordinary current world/region loan is lent to `on_call`.
Unknown, wrong-kind, departing and retired player handles do not route.
Resident messages use the same retained queue and exact REGION invocation,
but require the active source-region entity loan (including its saved-body
owner), not just the numeric ID. The receipt pins raw handle, UUID, world and
region. Each barrier resolves that held owner again without loading a chunk.
An unloaded, replaced, foreign or moved-to-another-owner body is not retargeted.
Player-as-entity handles remain refused; normal player targets use their own lane.
Chunk messages use the existing stable `chunk_at` directory and the current
FULL publication order of the exact ticketed level. A receipt pins that level
incarnation, world, source owner, handle, position and publication order.
Temporary event handles, foreign-world handles, unheld and withdrawn positions,
and load-chunk/keep-offline flags are refused. No new ticket is issued.
Current FULL residency and the exact order are checked again at delivery,
before the ordinary world-block loan, so stable directory handles reissued
after physical withdrawal cannot revive old queued work. The dispatch gate still checks scope and grant before copying.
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
backpressure fault escalation, offline/load-demand mail, cross-owner resident routing, global-to-player
lookup without a current source loan, or load/unload delivery.

The optional `calcite.plugin.ChicoryGlobalGuestPostFixture` uses actual local
Chicory guests. One has the explicit messaging grant and emits 300 distinct
posts; another is denied but can send its own global instance a zero-length
message. An unsuccessful following callback discards its staged send. The
recipient receives precise raw channel and copied payload in sender order.
Native controlled 130 µs mail costs split deliveries 70/70/70/70/20, with all
300 messages delivered exactly once. The controlled clock applies only to the
mail cutoff, never the guest runtime's own fuel or authorization.

The optional `calcite.plugin.ChicoryPlayerGuestPostFixture` drives two real
encrypted TCP peers through the existing cohort. Actual guest joins queue the
current Alex and Steve handles; each later regional callback resolves its own
name and live location. Wrong-kind/stale handles and offline retention flags are
refused. It separately runs the existing operator-granted local configuration
channel owner: a successful NET callback emits exactly its copied payload on
the following global callback, while a negative return discards its proposal.
Neither fixture adds a production capability or permits a new channel.

The optional `calcite.plugin.ChicoryResidentGuestPostFixture` uses actual saved
pig and item bodies in the stock Anvil entity owner. The real guest posts each
resident from its ordinary interaction region and reads the current exact wire
snapshot plus authoritative live NBT during delivery. A negative callback
publishes neither proposal. A complete physical flush/withdraw/reopen gives the
same UUIDs new handles: neither old queued message retargets the new instances,
and fresh receipts deliver both new handles. There is no ticket request,
arbitrary entity handle admission, changed capability or guest ABI version.

The optional `calcite.runtime.ChicoryChunkGuestPostFixture` uses the actual
ticketed owner reading an existing Anvil region. A real guest callback queues
the stable chunk handle, receives exact current saved NBT bytes and never
causes another disk read or ticket. A negative callback is rolled back. When
the owner withdraws and rereads the same physical column, the stable handle
is reissued but its FULL publication order changes; only the freshly posted
receipt is delivered. The physical saved bytes remain unchanged.
