# Advancement synchronization, protocol 779

The detached `PlayAdvancementPackets` codec covers:

- Clientbound advancement reset/update (134), including positioned definitions,
  parent IDs, title and description components, bare item templates, frames,
  background and display flags, grouped criterion requirements, telemetry,
  removal and nullable epoch-millisecond timestamps.
- Serverbound seen-advancements (51), distinguishing an open-tab request from
  a screen close.
- Clientbound selected tab (88), distinguishing explicitly clearing the selected
  tab from silently leaving it unchanged.

The pure tab projection uses owner-supplied advancement metadata. Like the pinned
original, opening a known root with display selects it, opening a known non-root
or root without display can clear it, and unknown IDs, screen close and repeats
do not produce a reply. The original tests for a display definition, not the
definition's separate hidden flag. This projection does not authenticate a
client, grant an advancement or install a session handler.

Supported icons have a caller-resolved item ID, positive count and empty
component patch. Patched/custom icons need a registry-backed component codec and
are refused rather than guessed. The decoder bounds packet and list sizes,
aggregate nested entries and NBT, and rejects unrecognized flags, malformed
resources, extra data and duplicate map/set entries. The codec preserves the
original producer's ordering; it does not compute layout, tree visibility,
player progression, rewards, save files or data fixes.

## Reproduce the checks

The committed fixture comes from pinned upstream Calcite
`2246d8100a78d9ab7784a3907e5d95fb0e051c80`. It builds a small synthetic
advancement tree using original `Advancements.made` and the original
`PlayerAdvancements.award/revoke/flush`. It records the first visible reset,
progress-only change, removal, hidden goal restored, invisible definition and
empty reset. It checks that a fresh player with nothing visible or a repeated
unchanged flush sends no update. The tab fixture separately projects
`Network.seen_advancements` using actual packet writers and source tree data.
It does not run a native server or authenticate an account.

Copy `tools/reference/advancement_wire_fixture.calx` into `src/` in a detached
upstream checkout and run:

```sh
calx build --release src/advancement_wire_fixture.calx -o /tmp/advancement-wire
/tmp/advancement-wire > /tmp/advancement-wire-779.txt
```

The captured file SHA-256 is
`aa61cb7bc47f62c84b56110a3d1489c7c9929e5e6473278a76b9c962e02d576a`.
From the Java project, run `./build.sh test`. An independent comparison with a
locally obtained official 26.4.1 server bundle:

```sh
python3 tools/check-vanilla-advancement-wire.py --bundle /path/to/official-server.jar --jdk25 /path/to/jdk-25
```

For a JRE instead of JDK, also pass `--ecj /path/to/ecj.jar`. Mojang's codec
accepts all 18 native packet bodies. Fifteen re-emit exactly without adjusting
map order. Three re-emit exactly when given the same already-decoded criteria
and entries in Calcite's recorded ordering. No Mojang asset or bundle is
included.
