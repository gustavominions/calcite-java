# Sound effects wire (779)

`PlaySoundPackets` implements three clientbound bodies for Minecraft 26.4.1:
`sound_entity` (119), `sound` (120), and `stop_sound` (122).
For a registered `sound_event` reference, the positive discriminator is one
above the connection's registry ID. Discriminator zero carries an inline
identifier and either an explicit binary32 range or absence (variable range).
No registry contents or sound assets are shipped. Callers must supply IDs from
the right registry. The category and playback seed are separate fields.

Position packets carry signed eighth-block integers. Their factory multiplies
by eight, truncates toward zero and saturates; e.g. -1.24 becomes -9, not -10.
The codec keeps raw coordinates; the official client's playback getter converts
those integers to binary32 first. Entity packets instead carry an entity VarInt.
Volume, pitch, and the optional fixed range keep their bits, including signed
zero. A stop-sound category and identifier filter independently; absence of
both stops all sources and sounds. The eleven source IDs include UI.

The Java parser rejects negative holder discriminators, unknown source IDs,
unknown stop flags, invalid identifier strings, truncated bodies, and trailing
bytes. It does not claim to reproduce stock behavior on invalid input.

## Verification

- `tools/reference/sound_wire_fixture.calx` includes the Calcite network
  projection with the original pinned registry, Stafford seed mixer, and
  protocol writers, at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It
  emits 21 small typed bodies: two stock registered holders, four direct
  holders (both positional and entity, each variable and fixed), plus stop
  variants covering all eleven sources. This is a packet writer witness,
  not a launch of the native level or a network test.
- Independently authored Java values match those 21 bodies in
  `src/test/resources/wire/sound-wire-779.hex` byte-for-byte, including
  saturated coordinates, entity IDs beyond one-byte VarInts, fixed range zero,
  and all projection bits. Tests also check every strict prefix, trailing
  bytes, malformed filters, raw binary32 values, and the registry discriminator
  at its maximum.
- The separate official 26.4.1 codec checker loads a caller-supplied,
  checksum-pinned server bundle, checks the two registry IDs and typed fields,
  and verifies that all 21 Java outputs are unchanged when re-emitted by the
  official Play protocol. It does not start a listener or contact a service.

Run from `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-sound.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

Use `--ecj /path/to/ecj.jar` for a Java 25 JRE instead of a JDK. To regenerate
the native hex, copy the Calx witness to `src/` in a disposable copy of the
pinned upstream and build it with
`calx build --release src/sound_wire_fixture.calx -o /tmp/sound-wire-fixture`.
Run it and capture stdout into `src/test/resources/wire/sound-wire-779.hex`.

This slice does not wire sounds into gameplay, plugins, entity subscriptions,
or the public server. No comparative performance claim is made.
