# Client brand session validation

Original Calcite CAL-3047 (#1797, 89ba09234), server/client_debug_info.calx
and server/network.calx: the client brand is set once across initial
configuration and play, even when its value is an empty string. The second
brand is a protocol failure, with disconnect.packetError. Registry
reconfiguration starts a fresh brand-validation epoch. A new client
connection has independent state.

Java uses the same state-only validator in LoginConfigurationSession,
RegistryReconfiguration, and the existing owner-ordered Play input path.
A brand accepted by initial configuration or by the current registry
reconfiguration counts against that leg's later Play brand. Retained
presentation metadata is not confused with a fresh received brand: a
registry leg with no new brand leaves its later Play allowance available.
A malformed first brand cannot consume the allowance; duplicate valid
brands close the ordinary owner input with the existing error path, not
continue into later gameplay packets. Existing mod-list quotas and their
persistence are unchanged by this narrow slice.

ClientBrandContractTest exercises fresh, repeated, empty, malformed and
reentry brand state with synthetic payloads. RegistryReconfigurationTest
adds local fresh and repeated brand cases around existing exact Calx packet
vectors. LoginConfigurationTest uses its existing local fixture; repeated
initial CONFIG brand yields disconnect.packetError. PlayerReconnectTest
uses its existing loopback test harness to verify CONFIG -> PLAY repeat,
earlier queued move applied, later queued move suppressed, independent peer
handling one Play brand and refusing a second, and fresh reconnect accepting
a brand. No authentication paths or external servers were changed or tested.
