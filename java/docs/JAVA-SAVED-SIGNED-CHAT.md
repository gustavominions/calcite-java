# Explicit saved-session signed chat

Protocol 779; original source pin `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
This route is not enabled by the default listener. Its owner must provide:

- the adapter minted by the same verifier-authenticated secure
  `ActivePlayChannel` handoff, with explicitly supplied certificate keys;
- a bounded audience allowlist and a trusted predicate for already paired tab
  entries (this route does not create tab admissions or infer them);
- a wall clock for signature/certificate timestamps and an explicit local
  moderation decision. No certificates or moderation are fetched from any
  service.

The route consumes only ordinary `chat`, `chat_ack` and
`chat_session_update`. It does not execute chat commands, introduce an unsigned
fallback, or send old signed messages that are no longer trusted. Delegated
policy may withhold a validated message or request original per-recipient
filtering. The adapter determines the sender from the verified result, not
from packet fields. The actual recipient's delivered cache and acknowledgement
window advance only when that transport is sent a signed message.
Signed content is not rewritten. Recipient settings, including an optionally
admitted Play visibility change, control delivery. A missing key/replayed
message gives the original red notice; invalid certificates close only their
own lease after the original encrypted Play disconnect. No registry reentry or
general chat commands, plugin moderation, spam policy, ranks/teams, or external
service integration are supplied by this slice.

The synthetic TCP test uses two independently verified profiles with
cross-claimed login UUIDs, ephemeral RSA keys, authenticated pinned registries,
and actual saved Anvil chunks. It checks the key announcement only to a known
tab viewer, ordinary and partial filtering, exact recipient cache/full-signature
choices, and that fully filtered or newly hidden chat doesn't consume a peer's
next delivery index. The peer's valid ACK and own session follow normally.
Its attempt to use the sender's certificate gives the precise disconnect;
the sender can still send another trusted message afterward. Replaying that
message gives the exact native red notice, and no world file bytes change.
The fixture rejects an equal but different login result as a conversation
binding. These claims do not extend to real accounts or a public server.

Independent pinned Calx and Mojang 26.4.1 codec checks cover the four fixed
control bodies. Use the existing local verified registry export to run the TCP
test. To regenerate the control fixture, add the reference source to a
detached pinned Calcite `src` and build it there:

```sh
cp tools/reference/SavedSignedChatControl.calx.txt /path/to/native/src/saved_signed_chat_control.calx
(cd /path/to/native && calx build src/saved_signed_chat_control.calx -o saved-signed-chat-control && ./saved-signed-chat-control) > src/test/resources/calcite/wire/saved-signed-chat-control-779.txt
JAVA_HOME=/path/to/jdk21 CALCITE_TEST_REGISTRY_SNAPSHOT=/path/to/pinned-registry ./build.sh test
python3 tools/check-vanilla-saved-signed-chat-control.py --bundle /path/to/server-26.4.1.jar --jdk25 /path/to/jdk25
```

Control fixture SHA-256:
`d6aebe1b3986c8453d2436e2634ba7670cb8401cd9fae004a5cf80060670ef26`.
