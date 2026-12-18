# Java Play client information (protocol 779)

The pinned Calcite source is `2246d8100a78d9ab7784a3907e5d95fb0e051c80`
(Minecraft 26.4.1). This is an explicit owner component. It does not change the
default listener, open a socket, alter authorization or connect client options to
the general Play transcript.

- Play's serverbound `client_information` (0x0e) uses the same fields as its
  Configuration equivalent (0x00). The request preserves the signed view byte,
  all eight raw skin bits, the locale (at most 16 UTF-16 units), chat choices
  and particle preference. It retains Calcite's enum defaults/wrapping and
  rejects trailing, oversized or truncated bodies before modifying state.
- The placed-player owner supplies its prior applied options, trusted optional
  profile ID, entity ID and established `PlayerChunkView`. On acceptance it
  can send an immediate `UPDATE_HAT` action only when skin bit 6 changes and
  the trusted profile exists. The client request never specifies the recipient,
  entity or profile identity. The caller remains responsible for Calcite's
  authenticated audience selection.
- The request does not change the active view. On the next explicit tracking
  tick the usual lower/server cap applies (unless the server forces a radius);
  only the changed view emits any forget/center packets. A changed signed
  request under a forced radius remains observable even when the view does not
  move. Wider-than-32 Calcite far-chunk sending is unavailable here.
- Native dirty metadata uses player slot 15, HUMANOID_ARM serializer 42, and
  slot 16, BYTE serializer 0. The tracker can drain the latest dirty values
  once per send phase, in slot order. Changing a slot and then restoring it
  before the drain still sends the slot, exactly as in Calcite. This component
  does not own other entity metadata or network delivery. An integrating
  tracker must merge any other dirty slots and select the actual viewers.

## Reproduction and scope

The original live reference is `src/test/play.calx`, `view_at_tick` (CAL-1351,
hat before forgetting old chunks) and `forced_view` (changed request, unchanged
distance). The checked-in detached witness executes the pinned
`ServerboundClientInformation` reader/writer, extracted original
`update_options` and signed `clamp`, and real `EntityData.pack_dirty`,
`in_view_all` and packet writers. The harness projects the pinned handler's
hat branch and generates the original fully sent, same-center forget order
without requiring the full server. This is not a rerun of the pinned full
live-reference tests.

To regenerate the fixture, copy the pinned `src` and `calx.toml` to an isolated
native build tree, symlink its `bench` directory beside them and run from the
Java project directory:

```sh
python3 tools/reference/build-client-information-native.py /path/to/pinned-calcite /path/to/native/src/client_information_fixture.calx
(cd /path/to/native && calx build src/client_information_fixture.calx -o client-information-fixture && ./client-information-fixture) > src/test/resources/calcite/wire/client-information-779.txt
JAVA_HOME=/path/to/jdk21 ./build.sh test
python3 tools/check-vanilla-client-information.py --bundle /path/to/official/server-26.4.1.jar --jdk25 /path/to/jdk25
```

The original fixture SHA-256 is
`b930af9e05979cea80fbead39020ff5f2589a0795aba491dee43fff4ffacef08`.
The stock codec checker re-emits nine Configuration/Play request bodies,
three hat writes, four dirty metadata packets and all 424 forgotten chunks
byte-for-byte. It also re-emits one request with out-of-range enum IDs and a
noncanonical true byte into the same canonical body as Calcite. Verification
uses the local checksum-verified bundle without launching the stock server or
shipping any stock data. A Java test drives real acknowledged synthetic
`PlayerChunkView` batches to prove the old radius and old sent chunks survive
until the tick; it is not an authenticated production login/client session.
