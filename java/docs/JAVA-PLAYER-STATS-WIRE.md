# Play statistics, protocol 779

The existing typed Play client command distinguishes `REQUEST_STATS` from
respawn and game-rule requests. `PlayStatsPackets` adds `award_stats` (ID 4):
an ordered list of the nine built-in statistic types and their value IDs in
the respective block, item, entity-type or custom-stat registries. Counts are
signed VarInts. The codec rejects truncated payloads, unknown type IDs, negative
value IDs, duplicate type/value pairs and lists above the stock-sized application
budget.

`PlayerStatsCounter` is an owner-thread component. Call `set` or `award` to
record counts, `markAllDirty` on join, and `respond` for an already admitted
player's decoded client command. The result contains that player's newly dirty
entries, including explicitly zeroed ones. No changes since the last request
produce an empty response, as does a missing registry view. Other commands
leave the stats untouched. The caller supplies the per-player registry view;
unknown values and custom items that the caller's vanilla view represents as
their bases are omitted. A new callable owner seam is not an enabled handler.

The snapshot reproduces the pinned original's specific iteration order: copy
the dirty hash set using its native reserve rule, then iterate the new
open-addressed stats table back to front. Rehashing, join, clearing a dirty
snapshot and retaining counts are covered. `fromDecoded` accepts an already
ordered, resolved list from a future loader and does not decode files or run
data fixers. Gameplay stat accrual, scoreboard callbacks, stats JSON/persistence,
optional connection-specific display remapping, production transmission and
measured performance are not part of this change.

## Reproduce locally

The committed text fixture combines original pinned registry keys with twelve
actual original Calx packet bodies (three requests and nine awards). To
regenerate it on upstream Calcite at
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`, copy
`tools/reference/stats_wire_fixture.calx` into a detached upstream `src/`
checkout; compile it using the pinned Calx toolchain:

```sh
calx build --release src/stats_wire_fixture.calx -o /tmp/stats-wire
/tmp/stats-wire > /tmp/stats-wire-779.txt
```

The reference invokes original `PlayerStats`, `stat_ids` and packet encoders;
the small fixture projects the `Network.send_stats` loop without running a
server or signing in. Captures cover empty and repeated reads, all nine types,
item hiding, unavailable registry views, storage/dirty resize, join resend
and signed lower wrapping and upper saturation. The deterministic corpus SHA-256
is `bf56719b9ee9d23b636961bd68917d22151ff1dcb19b583b6b58e261e17109b3`.

Run `./build.sh test` from the Java subproject. An independent offline
check against a local official 26.4.1 server bundle can be run with:

```sh
python3 tools/check-vanilla-stats-wire.py --bundle /path/to/official-server.jar --jdk25 /path/to/jdk-25
```

With a JRE, additionally pass `--ecj /path/to/ecj.jar`. The official check
compares 57 stock IDs, all three commands and nine award packets. Four award
packets are re-emitted by the stock decoder/encoder without changing their
byte order. Five preserve the same decoded mappings and are byte exact when
the official encoder is given the captured Calcite ordering. The stock decoder
is allowed to reorder unordered statistics maps. No Mojang bundle or generated
Mojang assets are shipped.
