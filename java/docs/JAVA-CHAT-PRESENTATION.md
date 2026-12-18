# Detached chat broadcast presentation (779)

`PlayChatPresentation` returns packet presentation choices for an
**already accepted** message and a caller-supplied list of active peers,
excluding the sender. It never discovers recipients, makes permission or
trust decisions, changes authentication, contacts moderation services, or sends
chat. The public listener and existing signed-message validator are unchanged.

For each selected peer, use the existing mask when the sender or peer filters
text, or an already authorized producer requires filtering. Otherwise use
pass-through. Fully filtered content is omitted for that peer. A hidden,
system-only, or excluded peer is not sent a player message and therefore
cannot advance its recipient index/cache through the plan. The sender's own
echo is pass-through, and only present for a nonexcluded sender with Full
visibility. The original computes the fully filtered warning from the
recipient filter condition even if that peer will not receive player chat;
a sender with Hidden visibility also does not see the warning. This is a
specification of the pinned behavior, not an instruction for callers to
bypass a filter, make moderation decisions, or mint an accepted message.

The separate `system_chat` body (ID 125) encodes a bounded unnamed text
component root then its overlay bit. The full-filter notice uses an unchanged
`chat.filtered_full` translation key and is not an overlay. The codec
rejects foreign opcodes, wrong text root kinds, truncation and trailing bytes.

## Evidence

- `tools/reference/chat_routing_fixture.calx` uses the original
  `server.text_filter.apply_mask`, the original signature cache and packet
  writers, with a detached copy of the recipient-selection conditions from
  `Network.broadcast_chat`, all pinned to Calcite
  `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. No native network handler,
  identity service, or live moderation runs. The fixture includes unsigned
  source/recipient preferences, hidden/system/excluded peers, forced full
  mask, sender echo and warning, and two original cache-packed signed packet
  forms containing opaque dummy bytes.
- Java drives the new projector through the existing unmodified
  `AuthenticatedPlayChat` owner adapter on a local synthetic unsigned test
  fixture and compares its recipient order, filter forms, indexes, echo,
  and warnings byte-for-byte with the native data. The two signed forms are
  checked strictly as wire structures, not passed off as verified signatures.
  Java also checks that skipped peers do not consume a delivery index.
- Mojang's locally loaded stock 26.4.1 chat-type registry creates the same
  chat holder. Its codecs decode and re-emit all **11** bodies exactly, and
  its actual mask implementation hides the selected UTF-16 units (including
  an emoji's surrogate pair) without changing the accepted raw text,
  cache-reference/full-signature form, or unsigned-content absence.

From `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-chat-routing.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

If passing a Java 25 JRE instead of a JDK, include `--ecj /path/to/ecj.jar`.
The comparator uses only a caller-supplied SHA-256-verified official bundle.
The release does not include Mojang assets, genuine signatures, secrets,
or any service integration. To regenerate the native hex, copy the fixture
into `src/` in a disposable checkout at the pinned SHA, build it via
`calx build --release src/chat_routing_fixture.calx -o /tmp/chat-routing-fixture`,
then capture stdout in `src/test/resources/wire/chat-routing-779.hex`.

This test is not a claim of complete chat ownership, authorization,
moderation behavior, or comparative throughput.
