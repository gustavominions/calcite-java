# Combat presentation packets (779)

`PlayCombatPackets` is a detached clientbound Minecraft 26.4.1 codec:

| ID | Packet | Body |
| --- | --- | --- |
| 26 | `damage_event` | affected entity, dynamic damage-type ID, optional cause/direct entity IDs, optional position |
| 44 | `hurt_animation` | affected entity ID and raw binary32 camera yaw |
| 68 | `player_combat_end` | signed VarInt duration |
| 69 | `player_combat_enter` | no fields |
| 70 | `player_combat_kill` | player ID and death-screen component NBT |

An absent source-entity reference is zero on the wire. An entity ID is encoded
as ID + 1, independently in the cause and direct fields. An entity ID of zero
is present (wire value one) and is not the same as absence. An explicit point
consists of three binary64 numbers. The codec preserves both references even
with a point: Mojang's client-facing `getSource` uses that point, rather than
resolving the entity references, when the point is present. The damage type is
an ID in the recipient's synchronized registry, not a static enumeration.

The parser preserves yaw payload bits, signed durations, and the death text's
NBT structure. It rejects malformed lengths/roots, negative encoded lookup
references or type IDs, truncation, and trailing bytes. It does not simulate
or validate nested components or promise identical malformed decoder behavior on
non-game values. No damage amounts, combat owner, permissions, damage physics,
world state changes, configuration, or public activation are involved.

## Evidence

- `tools/reference/combat_wire_fixture.calx` exercises the original
  `world.combat.CombatTracker` from Calcite
  `2246d8100a78d9ab7784a3907e5d95fb0e051c80`: a noncombat hit, entering
  combat, a normal additional hit, the exact 300-tick boundary, close/re-enter
  on the next tick, localized death text with actual tracker blame arguments,
  and close on death. The fixture projects this tracker output in original
  order through the pinned packet writers and adds independent source and
  raw-yaw vectors.
- Java independently constructs all 13 bodies in
  `src/test/resources/wire/combat-779.hex`. Tests verify byte-for-byte, preserve
  noncanonical NaN bits, distinguish a zero entity ID from absence, check the
  maximum encodable optional entity ID, and reject every strict prefix and
  trailing-byte expansion.
- The official 26.4.1 verifier independently loads the stock damage-type
  registry from a local, checksum-pinned server bundle. It checks which type
  the three used IDs really name, position precedence, typed text and yaw,
  and exact re-encoding of all 13 bodies. It launches neither server nor
  client, accesses no real accounts, and ships no official pack assets.

From `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-combat.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

When passing a Java 25 JRE instead of a JDK, add `--ecj /path/to/ecj.jar`.
To regenerate the native hex, copy `tools/reference/combat_wire_fixture.calx`
to `src/` of a disposable checkout at the pinned SHA, build with
`calx build --release src/combat_wire_fixture.calx -o /tmp/combat-wire-fixture`,
and save its stdout in `src/test/resources/wire/combat-779.hex`.

The evidence covers presentation transport only, not complete combat parity
or throughput.
