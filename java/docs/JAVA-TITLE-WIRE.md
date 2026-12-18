# Titles and action bar wire (779)

This detached Minecraft 26.4.1 slice implements five clientbound packets:

| ID | Packet | Payload |
| --- | --- | --- |
| 15 | `clear_titles` | reset flag; false only clears text, true also restores timing defaults |
| 90 | `set_action_bar_text` | text component over the hotbar |
| 115 | `set_subtitle_text` | subtitle component |
| 117 | `set_title_text` | title component |
| 118 | `set_titles_animation` | three signed fixed-width 32-bit durations, fade-in/stay/fade-out |

The codec preserves component NBT (including style and translation arguments)
and signed timing values. It checks packet bounds and top-level text tag
kinds, not every nested semantic field; invalid opcode, truncation and trailing
bytes are rejected. `PlayTitlePackets.presentation` is a separate pure
projection of the original plugin producer's bounded timing rule and order:
timing, then optional subtitle, then optional title. It keeps a present empty
string separate from absence. The standalone timing codec still preserves the
entire signed wire range.

## Verification

- `tools/reference/title_wire_fixture.calx` uses the **actual original**
  `HostBox`, `abi_v1.dispatch`, checked component normalization, and
  `collect_effects` at Calcite `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
  It creates a synthetic local player binding with empty registries sufficient
  for non-item text, queues all valid title/clear cases, checks rejection of
  negative and sum-overflowing producer durations, and projects the real
  queued changes through the native Play packet writers in the network's
  order. A translated action bar and signed extreme timings are additional
  original codec fixtures outside the plugin producer's narrower domain.
- Independently constructed Java packets match all 12 native bodies in
  `src/test/resources/wire/titles-779.hex`. The Java suite also tests malformed
  bodies, explicit empty subtitle, a component list root, and duration
  boundary behavior.
- Mojang's separate 26.4.1 Play codec reads and re-emits all Java fixtures, and
  verifies the component text/style/translation, clear/reset distinction, and
  exact signed timing. The checker only reads a SHA-256-verified local official
  bundle. No official pack content, credentials, or network service is needed.

Run from `java/`:

```sh
./build.sh test
python3 tools/check-vanilla-titles.py --bundle /path/to/26.4.1-server.jar --jdk25 /path/to/jdk25
```

For a Java 25 JRE instead of the JDK include `--ecj /path/to/ecj.jar`.
For native regeneration, copy `tools/reference/title_wire_fixture.calx` to
`src/` in a disposable checkout of the pinned upstream and use
`calx build --release src/title_wire_fixture.calx -o /tmp/title-wire-fixture`.
The original host has a large dependency graph; if whole-program linking
exceeds your machine's memory, use `calx emit-c --release --no-line` and
compile the emitted C and matching Calx native runtime serially. The fixture
prints hex to stdout.

No Java player/owner/plugin callback routing or listener is enabled, and
there is no comparative performance claim.
