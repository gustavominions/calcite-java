# Scoreboard objective, score, and team wire packets

This is a detached protocol 779 codec slice for Minecraft 26.4.1. It does not
enable scoreboards or teams on a listener or change Play ownership. It uses the
standard bootstrap-free Java build and existing bounded packet/NBT primitives.

| ID | Clientbound packet | Fields and variants |
| --- | --- | --- |
| 81 | `reset_score` | holder and optional objective; absence resets all of that holder's scores |
| 101 | `set_display_objective` | display slot and objective; the empty string clears the slot |
| 109 | `set_objective` | add, remove, or update; add/update carry text, integer/hearts rendering, and optional number format |
| 112 | `set_player_team` | add, remove, change parameters, add members, or remove members |
| 113 | `set_score` | holder, objective, signed VarInt value, optional text and number-format override |

Blank is an explicitly present number format distinct from absence. Styled
carries a root NBT style compound; fixed carries a text component. The codecs
keep component NBT rather than flattening it. Normal protocol strings use UTF-8;
text inside NBT uses Java's modified UTF-8. A team carries name tag visibility,
collision rule, optional color, and the full options byte. Member order and
duplicates remain wire data. Death-message visibility, team serials, objective
criteria, score locks, and score auto-update are not fields of these packets.

The decoder rejects unknown modes, slot/type/rule IDs, invalid top-level NBT
types, impossible collection counts, truncated bodies, and trailing bytes. It
does not promise to reproduce a reference decoder's behavior on malformed
inputs, or validate every field inside a text component's NBT. Semantic style
and component decoding remain the client's responsibility.

## Checked against two implementations

- `tools/reference/scoreboard_wire_fixture.calx` runs on Calcite
  `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It drives the original
  `world.scoreboard.Scoreboard` and applies the pinned network projection to its
  real ordered `Change`s: pre-tracking suppression, initial tracking and score,
  a second display, number formats, score updates, resets, clear and remove. It
  then exercises actual team state/options and emits the same mode/field
  projection with native protocol writers. It is not a live client session.
  All 25 body bytes are checked against independently constructed Java messages;
  there are 19 scoreboard bodies and six team bodies. Tests also cover every
  strict prefix and a trailing-byte extension of each native body.
- `tools/reference/ScoreboardWireOracle.java` lets the official Mojang
  `GameProtocols.CLIENTBOUND_TEMPLATE` decode and re-encode those same 25
  bodies plus all 19 display-slot IDs and all 16 team colors. The supplemental
  team cases cycle every collision/visibility ID and keep reserved options bits.
  All 60 are checked byte-for-byte and compared through official typed accessors.
  The checker verifies the local bundle SHA-256 before using it and includes no
  Mojang jar, assets, account, or network request.

From `java/`, run:

```sh
./build.sh test
python3 tools/check-vanilla-scoreboard.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

For a Java 25 JRE instead of a JDK, pass `--ecj /path/to/ecj.jar`. For fixture
regeneration, copy `tools/reference/scoreboard_wire_fixture.calx` into
`src/` in a disposable checkout of the pinned upstream. Run
`calx build --release src/scoreboard_wire_fixture.calx -o /tmp/scoreboard-wire-fixture`
and redirect its output into `src/test/resources/wire/scoreboard-team-779.hex`.

Gameplay commands, persistent scoreboard state, broadcasting and live owner
synchronization are deliberately outside this check. There is no throughput
claim.
