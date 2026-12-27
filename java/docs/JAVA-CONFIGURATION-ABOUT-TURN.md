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
