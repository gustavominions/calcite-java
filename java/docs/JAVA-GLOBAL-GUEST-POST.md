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
mail-phase analogue for the default fuel-only backend. Offline/load-demand mail, cross-owner resident routing, global-to-player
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

## optional raw-wall tick owner

The existing explicitly selected Chicory raw-timed backend now opts into the
shared raw wall fallback at its real cohort owner. The default fuel-only
backend and the standalone raw-call profile remain unchanged. No ABI version,
grant, fuel, normal default or network scope is widened. A normal global/region
event, command, task, suggestion or message shares the 10 ms tick meter until
the real tick ends. The meter uses the same pre-loan monotonic invocation
anchor (the #1819 guard), reduces that guard's 50 ms aggregate backstop by what
the tick spent, and records the CPU anchor only when the backend requested
diagnostics. A completed callback taking the tick over 10 ms rolls back its
effects and uses the existing module fault window. A later call when the
budget is spent is skipped without another fault. Interpreter traps keep the
existing fail-closed disposition. The raw candidate now admits kind 3 only
inside this managed shared profile.

The first mail is eligible while the shared budget remains. Later mail is
held once 90% is spent, except for a recipient already behind when retained
mail at the start of the tick occupies at least 512 messages or 4 MiB. That
recipient can run until the actual hard budget; an overrun faults rather
than disguising overload as unlimited deferral. The existing 1024/8 MiB
retention and oldest-first bounds remain intact. This implements the native
raw-wall accounting branch: CPU groups, CPU/held exclusions, replay verdicts,
native instruction-count adjustment to remaining time and a host shared cutoff
are not inferred. The existing per-call fuel remains in force, and the fixed
raw guard is still a backstop rather than a scheduler interruption.

The optional `calcite.plugin.wasm.ChicoryRawMailboxFixture` uses two real
admitted guests, explicitly granted 700 sends, the raw recipient's actual
guard and a controlled accounting clock. The FIFO delivery split is
70/77/77/70/70/70/70/70/70/56. Two crowded calls take 10.010000 ms total and
fault, an ordinary callback following 70 messages takes the same tick to
11.100000 ms and rolls back its staged post, hard-spent callbacks are skipped,
and the next tick is fresh. Each actual recipient payload is copied exactly,
with overrun output discarded. Controlled costs test the native raw-wall
budget decisions, not simulated extra capabilities or real-time performance.
The existing raw call-start and default 300-message regressions also pass.
