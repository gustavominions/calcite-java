# Game rules screen and difficulty requests (779)

`PlayGameRulePackets` covers the following Minecraft 26.4.1 Play bodies:

| Direction | ID | Body |
| --- | --- | --- |
| clientbound | 41 | `game_rule_values`: ordered resource-key/string pairs |
| serverbound | 58 | `set_game_rule`: up to 256 ordered stock registry-ID/string pairs, 64 UTF-16 units per string |
| serverbound | 4 | `change_difficulty`: wrapped four-state enum encoded as a VarInt |
| serverbound | 29 | `lock_difficulty`: Boolean |

The serverbound edits preserve duplicates and strings literally. They do not
parse Brigadier values, decide permission, change feature flags, or mutate a
world. Clientbound keys use resource identifiers rather than registry IDs; the
valid stock screen has unique keys. The Java decoder rejects duplicate screen
keys, unknown stock edit IDs, over-limit edits, truncated or trailing bytes.
The existing `PlayJoinPackets` outbound difficulty packet is unchanged and
included only as a regression fixture. There is no new game-rule owner,
difficulty lock policy, network binding, or default activation.

## Two independent checks

- `tools/reference/rules_wire_fixture.calx` drives the **actual original**
  `world.game_rule_map.GameRuleMap.shown()` and the original packet writers
  at Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. The normal
  screen contains 58 rules; the second scene enables and changes the
  experimental minecart rule alongside three ordinary bool/integer changes.
  Writer coverage includes a lone rule, an empty screen, all difficulty
  outcomes and lock bits, ordered repeated edits, quoted text, a string
  ending in a supplementary Unicode character at the 64-unit limit, and a
  256-entry edit of all stock rule IDs. No request is executed.
- Independently authored Java messages match all 17 native bodies in
  `src/test/resources/wire/game-rules-779.hex` byte-for-byte. The official
  Mojang 26.4.1 comparator verifies the complete 59-entry ID/key registry,
  checks typed decoded fields, and normally re-emits 15 bodies exactly.
  The two full clientbound snapshots contain unordered maps in Mojang's
  decoder, whereas Calcite intentionally emits in its pinned order. All
  entries match as maps; the official encoder matches the original bytes
  for both snapshots when supplied that same order. This does not treat
  a map's natural iteration order as a cross-server protocol requirement.

From `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-game-rules.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

Use `--ecj /path/to/ecj.jar` for a Java 25 JRE instead of a JDK. The checker
only uses the caller's checksum-verified local bundle; it does not ship
official assets or contact a server. To regenerate the original fixture,
copy `tools/reference/rules_wire_fixture.calx` into `src/` of a disposable
checkout of the pinned upstream, use
`calx build --release src/rules_wire_fixture.calx -o /tmp/rules-wire-fixture`,
and save its stdout to the native hex fixture.

No gameplay parity or performance assertion is made.
