# Incremental world-border wire packets (779)

`PlayBorderPackets` implements the five Minecraft 26.4.1 clientbound
updates to a world border already initialized:

| ID | Packet | Body |
| --- | --- | --- |
| 91 | `set_border_center` | two binary64 center coordinates |
| 92 | `set_border_lerp_size` | current and target binary64 diameters; remaining ticks as signed VarLong |
| 93 | `set_border_size` | one binary64 diameter |
| 94 | `set_border_warning_delay` | raw warning-time setting as a signed VarInt |
| 95 | `set_border_warning_distance` | warning blocks as a signed VarInt |

The codec preserves raw numeric bits and widths, with no distance/time unit
conversion, game limit, or clamping on the wire. It rejects truncation,
trailing bytes, unrelated opcodes and overlong VarInt/VarLong encodings.
`PlayLevelInfoPackets.readBorder/writeBorder` read/write behavior remains unchanged
and separate. The Java code does not alter a realm's border, route packets,
or decide whether a transaction publishes an update.

## Checked behavior

- `tools/reference/border_wire_fixture.calx` drives the original
  `world.border.Border` at Calcite
  `2246d8100a78d9ab7784a3907e5d95fb0e051c80`, applies the same setter
  projections as the original network, and uses the original packet writers.
  It starts from a 512-block native initialize, changes the center and both
  warnings, sets a static size, interrupts a running shrink using the current
  size (320 after two real ticks) and a duration above 32-bit range, handles
  an equal-size request as static, and tests a center change during a four-tick
  lerp without ending that lerp. Raw signed and binary64 extremes are
  separate writer-only vectors, not simulated-world settings.
- The Java check authors the 15 incremental packets independently and
  compares all their bytes plus the untouched initialize body with
  `src/test/resources/wire/border-779.hex`. It tests both routing directions
  between initialize and increment APIs, strict prefixes and trailing bytes,
  signed zero, NaN payload bits, and full-width timing.
- The official 26.4.1 decoder and encoder process all 16 exact bodies
  (include initialize). The comparator also applies twelve non-extreme
  cases to a disposable stock `WorldBorder`, steps it through six actual
  ticks, and builds the official packets back from that state. It verifies
  interrupted lerp, equal-size collapse and independent center/warning state.
  No listener starts and no official asset is included.

From `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-border.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

For a Java 25 JRE rather than a JDK, pass `--ecj /path/to/ecj.jar`. The
official checker verifies the SHA-256 of the local bundle before use.
Regenerate the native evidence by copying the Calx fixture to `src/` of a
disposable checkout of the pinned upstream; compile
`calx build --release src/border_wire_fixture.calx -o /tmp/border-wire-fixture`
and save its stdout as the hex fixture above.

This is a compatibility check, not evidence of activation, border-owner
parity or comparative performance.
