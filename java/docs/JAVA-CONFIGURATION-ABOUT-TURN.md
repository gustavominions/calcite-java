# Initial configuration About owner turn

Native CAL-3047 (#1797, `89ba092342`), `src/server/network.calx`:
`schedule_about` places only `minecraft:brand` and `minecraft:mod_list`
into the scheduled `Other(Inbound.About)` lane after the registered
plugin callback. `client_about` uses the existing client debug-info owner
on the server tick. The brand and mod quotas/duplicate rules are in
`src/server/client_debug_info.calx`; registry reconfiguration resets that
state. No additional channel or player authority is introduced here.

The prepared cohort's verified initial CONFIG path now queues these two
payloads on its existing configuration-events tick owner. The FIFO is
cut atomically before processing the existing 64-event turn budget:
work arriving during execution is retained in order for a later turn.
The registered configuration callback remains the existing callback with
its existing channel gate. Only the owner mutates the brand/mod state.
The existing configuration writer alone sends disconnect.packetError if
the turn rejects the payload, even if the socket sends nothing further.
The ordinary configuration input packet/byte bounds still bound pending
work. Outstanding futures are cancelled at configuration-leg exit.
Before constructing immutable prepared-world metadata and returning the
final accepted configuration, the writer waits for prior About turns.
Registry/tag transmission can continue while those turns are pending.

`LoginConfigurationTest --about` uses real encrypted local fixture
connections, both compressed and uncompressed, to establish:

* registry/tag transmission while the brand and mod work is queued;
* the existing registered brand callback before About enqueue, with an
  unregistered channel not enqueued;
* independent duplicate-brand and duplicate-mod rejection only on the
  second owner turn, with exact disconnect translation and no further
  input needed to wake the writer;
* late brand between server finish and client ACK retained in the final
  verified metadata.

`ConfigurationAboutTurnCutTest` directly exercises the production
cohort turn-cut queue (two batches with mid-cut arrivals; 80 tasks across
64/16 existing-budget turns). The full `LoginConfigurationTest`,
`ClientBrandContractTest` and `RegistryReconfigurationTest` also pass.
Independent encrypted `PlayerReconnectTest.connectionBrand` and
`connectionModList` checks against this candidate confirm CONFIG to PLAY
continuity, prior ordered Play rotation, terminal duplicate rejection,
later movement refusal, independent peer and fresh connection behavior.

The existing owner-ordered PLAY and registry-reconfiguration paths are
not changed. Standalone transports without a cohort owner retain their
existing immediate validation. This focused stock scheduling slice is
not a complete native generic scheduled-packet or plugin event timing
port: broader registered-plugin ordering in PLAY, all native plugin
reload combinations, and full native preparation/finish interleaving
remain unverified. #1797 therefore stays partial. Mojang/proxy
verification, permissions, quotas, accepted channel names and ordinary
recipient gates are unchanged. No external authentication or official
client claim is made.

## Native debug failure words and ordered physical block controls

The native owner reports the rejected brand's packet label and
the prior brand, or a generic custom-payload packet label and the
duplicate mod/property's old/new values. The native mod owner first
builds Identifier JavaHashMaps (including last declaration for
same-packet duplicate keys), then charges the existing count and
UTF-16 storage quotas. Java now preserves that map traversal and
exact state failure words. The native Unicode escape set guards
terminal and invisible codepoints, literal backslashes, line
separators and tags. These are strictly the native existing debug
fields (no raw invalid-packet body, new connection data or other
payload logging). The exact escaped two-line packet error is
published once on the actual rejected About state owner; the verified
active Play peer receives one ordinary loss line on its real closure.
Its packet still tells only `disconnect.packetError`. The existing
connection owner now retains the precise cause through initial
CONFIG, ordinary PLAY or registry reconfiguration instead of a
generic exception with that key. No quota, packet cap, authorization
or disconnect translation changes.

The existing validated PLAY callback now runs before debug state
acceptance, like the corresponding initial CONFIG callback already
does. A structurally malformed mod payload is not passed to that
callback; it still receives the existing scheduled rejection.
The actual encrypted PlayerReconnect fixture observes a registered
mod_list channel's valid duplicate callback before terminal, the
independent peer's first valid property callback, and a malformed
payload that never reaches this callback. No new channels or ability
are registered by production code. This is the relative callback/state
order in the existing Java owner cut, not native general socket-read
plugin callbacks ahead of every previously scheduled packet.

Actual encrypted `SavedFloorLeverTcpTest --about` extends the
native CAL-3047 lever proof. Two independently isolated saved
north-floor levers are both admissible and both power in the
positive control. Each of the duplicate-brand and duplicate-property
bursts keeps the first lever mutation, rejects the second and produces
exactly one terminal disconnect plus the native escaped packet error
and one loss line. Both reopened physical Anvil block states match the
source expectations. Native CAL-1424 control characters are used in
the duplicate reason and logs. `ClientDebugDiagnosticsTest` verifies
the exact two-line error format, old/new values, escaped invisible and
terminal controls, Identifier map traversal/collapse and structural
callback preflight. Full encrypted initial/reload/PLAY and independent
peer/reconnect regressions pass.

This is stronger stock semantics and logging evidence, but #1797
remains partial: the existing generic custom-payload size cap is
unchanged, native global scheduled-packet/read callback interleaving,
all plugin reload combinations and unadmitted channels stay outside
the current Java owner. Standalone ownerless configuration remains
immediate by design; no new plugin event or broader authority is
introduced.

## Verified cohort shared read cut

CAL-3047's actual network CustomPayload handlers invoke registered hooks as
packets are read, but put only About state acceptance in the scheduled queue.
The Java stable verified Play reader now admits callback-ready payload receipts
into the same global owner read FIFO as existing registered initial CONFIG
callbacks. This queue is sealed before any scheduled About work or world/peer
tick drains. Read receipts retain the existing per-peer bounded inbox slot;
the owner marks them accepted exactly once and still processes their About
brand/mod state at the original packet position. If a peer's callbacks overflow
the current read cut, its ordinary scheduled packet drain waits, without
blocking independent world work. A reserved share of the existing 64-event
owner budget prevents configuration admission starvation. Structurally invalid
payloads, callback-size refusals, unregistered channels and decoder limits
remain on the old routes; no reader thread invokes any plugin or accesses
mutable gameplay. Replay and phase-switching readers retain the older owner
path (the stable reader must not interpret CONFIG IDs as PLAY).

StockGlobalAboutReadTcpTest uses the actual encrypted direct ticketed cohort
and the ordinary registered-channel callback. A deliberately held world-owner
cut lets both readers accept earlier moves and later valid About bodies.
Their ordinary latency replies prove each reader reached its fence without
running the plugin. After release, all three callbacks run in the observed
cross-peer read order (old brand A, mods B, duplicate brand A) before even
the already queued movement A. Scheduled state still accepts the first move,
rejects the duplicate with the existing exact cause, drops later A movement,
and preserves the independent B connection/save. This does not claim a complete
global native scheduled gameplay FIFO across arbitrary players, arbitrary
off-thread plugin events, or registry reconfiguration read demultiplexing.

## Stable registered cohort scheduled gameplay FIFO

Native run_scheduled pops a global queue in arrival order and checks the
actual connection identity and closing state before applying its packet.
In the direct, ticketed stable Play cohort that already has a registered
payload owner, the Java reader now binds a monotone receipt to its own
bounded inbox atomically with the shared admission sequence. The existing
raw byte body is cloned once. Callback receipts are published in the same
cut; no other peer's authenticated exchange can consume them. The global
owner seals a sequence cutoff before the read-callback turn and does not
drain later receipts during that tick.

The ordinary player and packet turns now expose their existing begin,
one-packet dispatch, and finish to the coordinator. It starts the owner
turns, merges at most one head per active peer with a min-heap, and keeps
the existing per-peer packet limit. If the earliest head cannot run, the
remaining global receipts wait for the next cut; a closed/rejected exchange
cannot submit later actions. The original dispatcher, inventory and motion
owners, terminal translations and final per-peer end-tick and chunk phases
are retained. The ordinary tick scratch is reused rather than allocating a
new turn object on every tick; paths not using the verified global receipt
owner retain their raw inbound byte buffers and original single-peer flow.

StockGlobalAboutReadTcpTest now deliberately submits B's move before A's
move despite opposite connection admission order, then another B movement
after A's duplicate brand and refused later movement. Real latency reply
fences establish read order. The exact trace is three cross-peer read
callbacks, followed by B, A, B mutations, not admission-order A, B, B.
The duplicate terminates only A's exchange and B saves normally.

This closes the stable registered PLAY receipt-order slice. The world tick
still uses Java's existing phases; global interleaving with every native
CONFIG task, signed-chat processing, replay, registry-switching or unbound
transport, and the native fast movement decoder are outside it.
