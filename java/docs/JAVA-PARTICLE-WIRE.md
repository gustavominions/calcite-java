# Level particle wire (779)

`PlayParticlePackets` covers Minecraft 26.4.1's clientbound
`level_particles` body (ID 49). The packet begins with a stock
`particle_type` ID and that type's unframed options. Then come two independent
visibility flags, three coordinates, three spread values, three maximum-speed
values, a signed VarInt count, and the default/alternative/alternative-with-speed
randomization ID. A count of zero remains zero; the codec does not simulate the
client's random draws.

The stock registry table contains 128 names and IDs, of which 104 types have no
option bytes. Supported option-bearing types include block state, geyser and
geyser impulse, color/spell/dust/transitional dust, scalar power/roll/radius/pop
chance, block-source vibration, trail, and shriek delay. Option types and stock
IDs have distinct Java representations, so the encoder cannot pair a block
payload with a color-only ID. The existing `BlockPos` format represents
vibration positions; scalar options and motion preserve their binary values
without the command parser's validation or an instruction to spawn anything.

Item-template particles and entity-source vibrations are explicitly unsupported;
the decoder will not try to skip unidentified variable-length bytes.
Custom/modded IDs are not inferred. Unknown type/randomization IDs, negative
block state IDs, truncated bodies and trailing bytes are rejected. There is no
world effect, command execution, audience selection, default listener change,
or performance assertion.

## Reproducibility

- `tools/reference/particle_wire_fixture.calx` uses the pinned original
  `particle_type` entries, network option projection, packed block position,
  and Play packet writer at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
  It records 26 bodies encompassing every supported nonempty option type,
  three example no-option types, every randomization, and distinct flag
  combinations. It is a native packet witness, not a live level or client.
- `PlayParticlePacketsTest` independently constructs those 26 messages,
  checks byte-for-byte and Java decoding, then covers all 104 no-option IDs,
  every strict prefix, trailing bytes, unsupported choices and raw float bits.
- Mojang's official 26.4.1 registry and `GameProtocols.CLIENTBOUND_TEMPLATE`
  independently check all 128 IDs/names and classify exactly the same 104
  no-option types. Its typed codecs consume and exactly re-emit all 26 native
  cases and 104 supplemental no-option cases. No official jar or assets are
  included; the comparison verifies a caller's local bundle by SHA-256.

From `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-particles.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

Use `--ecj /path/to/ecj.jar` when passing a Java 25 JRE instead of a JDK.
To regenerate the hex, copy the native witness to `src/` in a disposable
checkout of the pinned upstream and run
`calx build --release src/particle_wire_fixture.calx -o /tmp/particle-wire-fixture`.
Copy its stdout into `src/test/resources/wire/particles-779.hex`.
