# Explicit authenticated Play chat adapter

Pinned reference: `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80`, Minecraft
26.4.1 / protocol 779. No default listener invokes this adapter.

`ActivePlayChannel.bindChat(trustedCertificateKeys)` is available once, only on
the real Play callback after online authentication and the verified
pre-chunk sequence. It obtains the profile and secure-chat flag from the
connection, not from a packet, an arbitrary UUID, or a fabricated
`LoginConfigurationSession.Result`. Packet owner state is confined to its first
owner thread and cannot be used after its Play transport scope ends. Authorities
are injected by the caller; nothing is fetched from a service.

The adapter accepts chat messages, last-seen ACKs, and chat session changes.
Acknowledgements are validated before message content. The original visible
failure outcomes are preserved for invalid ACKs/characters, hidden chat,
missing or invalid message signatures, and expired or wrongly bound keys.
Without a session and with secure chat disabled, the unsigned message is
reconstructed with server time; the client cannot make it signed by supplying
a signature. With secure chat enabled that fallback is refused. An accepted
session produces an explicit tab-list announcement rather than broadcasting it.

An owner handling commands can explicitly dispatch `supportsCommandPacketId`
to the same adapter. A `RequestRouting` carries the command after character
and, for signed commands, acknowledgement validation. Parse the command with
the authenticated player's permissions and pass the resulting signable
arguments to `validateCommand` once. Execute only a `CommandAccepted`
result, using its validated messages for signed arguments. A notice or close
result must be handled before execution. Argument signatures advance the same
chain used by ordinary chat. The overload taking a permission level and
snapshot-name provider obtains spans from the pinned command grammar.
Unrestricted literal parsing can recover spans for a signed packet after a
permission change. Execution still requires a fresh permission-aware parse.
This API does not automatically enable command routing in the bounded chat audience.

An owner can explicitly deliver an accepted message to an authorized recipient.
The code carries the original signed text and signature, maintains recipient
indices, packs the recipient's last-seen signature cache and state, suppresses
filtered or hidden player chat, and reports if the pending window requires a
disconnect. Commit returned packets to the writer in order, or close the
transport. Command routing, rate limits, text-filter decisions, plugin events,
audience selection, and live key distribution are still owned elsewhere; this
is not a complete chat service.

`./build.sh test` exercises an encrypted and compressed loopback with two locally
signed messages, a valid acknowledgement, a cached signature, invalid-ACK
disconnect, and a certificate bound to the claimed rather than verified
profile. RSA keys are ephemeral local test keys. Earlier native fixtures also
check raw signed data, exact wire bytes and the rotating ACK checksum.
