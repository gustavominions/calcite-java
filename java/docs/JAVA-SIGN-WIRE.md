# Sign editor and standalone block-entity data (779)

These detached Minecraft 26.4.1 wire APIs implement:

| Direction | ID | Packet |
| --- | --- | --- |
| clientbound | 62 | `open_sign_editor`: packed block position, then side VarInt |
| serverbound | 62 | `sign_update`: packed block position, exactly four strings of up to 384 UTF-16 units, then side VarInt |
| clientbound | 7 | `block_entity_data`: packed block position, block-entity type registry ID, unnamed compound update tag |

A sign side is back (0) or front (1), not a Boolean sent before the lines.
The open and edit packets share the numeric ID in opposite directions.
`PlaySignPackets.opening` preserves the pinned server's sequence of the
existing `block_update` followed by opening the editor. The line strings are
raw here; the server owns filtering, authority, sign wax/editability, and
saved changes. Nothing in this layer opens an editor on a connection or
submits/modifies a sign.

`PlayBlockEntityDataPacket` preserves a caller-supplied update compound and
raw network type ID independently from chunk-local block entity position
packing and disk saves. The caller must supply a tag projected for that type,
and IDs from the relevant registry. An empty update is an empty compound,
not a missing NBT tag. This codec does not construct arbitrary kinds' tags
or send disk metadata. Java declines invalid sides, impossible/oversize line
payloads, negative type IDs, noncompound update roots, truncation, and
trailing bytes.

## Native and official checks

- `tools/reference/sign_wire_fixture.calx` uses the original
  `strip_color`, sign style/line projection, block-entity update tags,
  registered types and protocol writers at Calcite
  `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The block state precedes the
  editor in the same order as the original network. The fixture has front
  oak and rear hanging sign inputs, actual style retention/legacy color
  strip, a synthetic supplied filtered variant (no external moderation),
  removal of disk-only fields, an empty statue tag, and a 384-unit line
  ending in a supplementary character. It is not a live session.
- Java constructs all ten packets independently and compares their bytes
  against `src/test/resources/wire/sign-779.hex`. Malformed prefixes, bad
  direction bodies, over-limit lines and wrong NBT roots are also rejected.
- Mojang's offline 26.4.1 codecs separately check the stock default oak and
  hanging sign states, both sides, actual registry type names, and compound
  payload fields, then re-emit the ten bodies.

From `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-signs.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

For a Java 25 JRE instead of a JDK add `--ecj /path/to/ecj.jar`. The checker
uses a supplied checksum-verified official bundle and includes no official
assets. To regenerate, copy the Calx fixture into `src/` of a disposable
checkout of the pinned upstream, then build
`calx build --release src/sign_wire_fixture.calx -o /tmp/sign-wire-fixture`.
Capture stdout to the hex fixture. If the native dependency graph exceeds
your build memory, `calx emit-c --release --no-line` followed by serial
compilation of its C and matching Calx runtime also works.

No owner routing, storage mutation, live listener, or throughput claim is
included.
