# Verified 26.4.1 Play wire bootstrap

Reference: `ellipog/calcite@2246d8100a78d9ab7784a3907e5d95fb0e051c80` (Minecraft
26.4.1, protocol 779). The default listeners still reject gameplay.

## Verified against Calx

The isolated opt-in clean-join seam sends these eleven packets in the original's
order: login, change_difficulty, player_abilities, set_held_slot, update_recipes,
entity_event, commands, recipe_book_settings, recipe_book_add, player_position,
and server_data. It receives the verifier's authoritative profile, prepares
spawn after registries/tags and before emitting configuration finish, then admits
only after a valid client acknowledgement. Abandoning the socket before that
acknowledgement releases the reservation without admission. The port tests the
prefix and the longer bootstrap over the negotiated encrypted transport.

The Java suite compares 24 distinct packet bodies with direct stdout captured
from two fixtures compiled against the pinned Calx source: the four opening
packets, seven subsequent join packets, five chunk cache or batch controls,
one batch acknowledgement, and seven movement and lifecycle packets. This
covers command argument fields and suggestions, untampered profile handoff,
fixed-width and variable-length numbers, positions and flags, known packs,
strict packet boundaries, and loss of the connection during spawn preparation.
Regenerate a fixture by copying `tools/reference/play_prefix_fixture.calx` or
`tools/reference/play_bootstrap_fixture.calx` into `src/` in a disposable
checkout of the pinned upstream, building with `calx build --release`, and
comparing stdout with the corresponding hex file in `src/test/resources/wire`.

## Independent Mojang comparison

The official 26.4.1 bundle has SHA-1
`20079a472e74225dc17f924ae69eb7710b372f58` and SHA-256
`ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96`.
It is not distributed in this fork. The initial four Java packets were checked
using upstream's PacketCheck and JDK 25. The three scalar packets reencode byte
for byte, while vanilla treats the login dimensions as an unordered set.

For the additional packets, Mojang's bound Play codecs reencoded the eight
serverbound and eleven further clientbound kinds byte for byte. Mojang decoded
both update_recipes fixtures and preserved exact property-set membership and
stonecutting entries after reencoding. It may reorder the item IDs in a
furnace property set. The Java codec keeps Calcite's pinned wire order; raw vanilla
reencoding is not an order-sensitive oracle for entry sets.

The checker is independently rerunnable (add `--bootstrap` to check the 21 additional packets) (Python 3.11+, clean
pinned upstream checkout, JDK 25, local official bundle and `./build.sh test`):

    python3 tools/check-vanilla-play-prefix.py --upstream /path/to/calcite \
        --bundle /path/to/26.4.1/server.jar --jdk25 /path/to/jdk25

## Limits

This is not a full network join or live session. Optional plugin and scoreboard
packets, registry-patched inventory, complete chunk delivery, signed chat
verification and the stateful play loop are not covered by this seam.
Nonempty stonecutting and book displays need registry-aware encoding; the
registry-neutral reader rejects them, as upstream's standalone reader does.
The transport codecs do not replace authoritative movement validation or
world-placement logic. Performance parity is not established by these tests.

## Optional configuration policy

Localized code of conduct is a separate, opt-in configuration task after tags
and before spawn preparation. The client's language is matched case-insensitively,
then `en_us`, then the first configured text, following Calcite. CR/LF and
legacy color-code handling also follow its text normalization. Valid Pong and
CustomClickAction messages are no-ops; unsolicited cookie or keepalive
replies receive the corresponding original translated disconnect. This bounded
transcript does not schedule periodic keepalives, run plugin tasks, or load
policy files automatically. Six native configuration vectors are in
`src/test/resources/wire/configuration-tasks-779.hex`; their generator is
`tools/reference/configuration_tasks_fixture.calx`.

An optional server-owned resource pack follows the conduct task if configured;
otherwise the offer follows the tags directly. The server does not fetch the
pack itself. Accepted and Downloaded are progress only; terminal status ends
the task, except that declining a required pack receives the original
translated disconnect. This stage does not enable pack offers on any public
listener, perform a client download, route plugin-defined resource packs, or
alter the default no-pack path. The Java loopback and standalone codecs
compare against eleven native Calx resource-pack bodies in
`src/test/resources/wire/resource-pack-779.hex` (two offers, eight statuses,
and the required-pack disconnect).


## Clean pre-chunk tail and explicit Play handoff

The ordinary fresh join fixture now covers all 22 packet bodies in the exact
order of upstream `test.play.joining()`, through the player's inventory:
the first eleven above followed by two tab-list initializations, border,
world time, spawn position, initial load event, tick state and step, chunk
view center, post effects and inventory. Optional weather events can be
inserted before the load event. The initializing player entry must match the
authenticated UUID, name and profile properties. Tab-list fields and key
encoding do not implement signed chat verification.

`PreparedSpawn.preChunkTail` is opt-in; keeping it empty preserves the former
eleven-packet behavior. `runWithPlayConversation` requires this complete tail
and gives the caller a scoped encrypted/compressed channel only after it has
been sent. No listener invokes this path by default. The caller must supply
authoritative state, manage socket deadlines, and implement chunks and active
gameplay. One reader is bound to the callback thread and the first writer claims the write
side for the conversation. The tested callback can send its Play response from
a separate writer without enabling any second reader or writer.

The native level-tail fixture has 13 bodies: the eleven ordered tail packets,
one selective tab-list update and one removal. Its generator is
`tools/reference/play_level_fixture.calx`. The official Mojang checker accepts
all 13 Java bodies; rerun using `tools/check-vanilla-play-prefix.py --tail`
with the same paths as above.

## Signed-chat wire formats only

`PlayChatPackets` handles seven independently verified 779 fixtures: chat
with and without a signature, standalone last-seen acknowledgement, command,
signed command, player chat and disguised chat. The fixtures exercise the
signature dimensions, wrapped cache reference, full cached signature,
last-seen bits/checksum, and partial filter encoding. Both native Calx fixture
bytes and Mojang round-trips agree. Use the checker with `--chat` for the
Mojang verification. These fixture signatures are synthetic bytes; neither
message signature validation, authority trust, replay verification nor
broadcasting is enabled by the codec.

`SignedChatValidation` adds an opt-in per-player verification primitive and
chat-session update codecs. Certificate keys must be injected as trusted
public keys; there is no network lookup or automatic trust fallback.
The authenticated UUID is part of the certified key payload, and the chat
session UUID, chain index, salt, floor-rounded epoch seconds, exact UTF-8
and last-seen signatures are all covered by the message signature. Native
Calx comparisons cover the signed payload (including a negative epoch
value) and acknowledgement checksum; cryptographic tests use only local
ephemeral keys to verify wrong identity, replay, ordering and expiry
rejection. The ACK window refuses invalid offsets or unknown/forgotten
acknowledgements and enforces the pending ceiling. This primitive is not
wired to a production chat handler, plugin routing, trust-key updates
or broadcasting.
