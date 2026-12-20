# Detached world-folder compatibility oracle

The experimental `world_folder` v6 probe handles the sealed
world-folder operations in a bounded in-memory filesystem. It applies lexical
allowlist rules and resolves only virtual fixture entries; fixture paths and
links never read, create, follow, rename or delete host files. Session markers,
level and player backups, JSON and NBT are represented solely as fixture bytes.
The Java port does not change the active server's open, lock, migration or
persistence behavior.

The sealed suite covers world open/close, metadata existence checks, NBT
load and fallback/retry, level-version checks, saved data, player data fallback,
statistics and advancements JSON, lexical link policy, and a selected
historical player migration subset. The latter includes real respawn, UUID,
entity and equipment transforms, typed map order and bounded early item
componentization. Unknown migration schemas or shapes may return
`unimplemented`; this does not claim the complete data fixer, arbitrary modern
or legacy worlds, Windows filesystem semantics, or engine-level parity.

Opt in with `--experimental-world-folder` on Linux or Windows, independently of other
experimental probes or local game-asset flags. The oracle is omitted from
the default adapter hello. It does not require a local game asset bundle for
the Java implementation. A strict reference comparison uses pinned Calcite's
verified native adapter and recorded Mojang hashes.

The virtual tree always uses slash-separated keys. The Windows profile can replay the 224
portable cases in the sealed inventory.
The 34 link cases stay Linux-only; the Windows profile rejects link creation
and does not model a directory occupying `session.lock`. Enabling the probe is
not evidence of a native Windows match: use a fresh Windows run to measure it.

On Linux, all 258 sealed cases previously matched both pinned Calcite and the recorded Mojang hashes.
A fresh independent run of the same official implementation matched 257
byte-for-byte; in one historical player upgrade, two adjacent NBT compound
keys appeared in a different order with identical decoded values. The
recorded and pinned-Calcite comparisons are not normalized.

### Detached 4899 spectator game rule

`SavedGameRulesFileFix` plans a replacement for `data/minecraft/game_rules.dat` in the 4772 or later layout, without opening a world. For an older hardcore singleplayer save, an existing spectator rule becomes `1b`. The fix does not add an absent rule, create an absent file, or treat a list or scalar as a compound. It refuses pre-4772 layouts; it does not run the earlier file moves or update `level.dat`.

To replay the 12 sealed inputs against a locally built native adapter and check the Java projection:

```sh
./java/build.sh test
python3 java/tools/check-filefix-game-rules.py --upstream /path/to/pinned/calcite \
  --native /path/to/native-adapter --native-receipt /path/to/native-build.json \
  --build java/target/jdk-build
```

The native fixture worlds are disposable. The checker verifies the original adapter's full outputs against the sealed strict-math Vanilla hashes, then compares only Java's typed game-rule output and missing-file message. This is not full `filefix` probe parity.

### Virtual post-layout filefix

`--filefix-post-layout-slice` compares complete `filefix` v3 output for
already-moved 4772–4898 worlds containing only typed level metadata and
optional game rules. It uses the same typed spectator-rule fix, stamps
the level's version, and produces the virtual hard-link transcript
and final file tree. The optional old level backup is omitted as in the
original. Java does not open, write, move, or lock any world files.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --filefix-post-layout-slice --probe filefix --gate observe --report target/filefix-post-layout.json
```

All three filefix slices can also be replayed on native Windows. The adapter
checks for atomic moves and hard links using a disposable directory on the
Windows temp volume, not any fixture path or saved world. File names that
alias or use nonportable Windows spellings are outside the virtual profile.
Interrupted upgrades parse move paths with the host JDK; even drive-relative
and root-relative Windows paths are refused. Only logged paths and exceptions
are slash-normalized; file contents and NBT are left alone. To compare all
175 fixtures, run the inventory command above with all three filefix flags,
a native reference built for that host, and `--record-replay-inputs`. A Linux
replay does not verify Windows or the live server migration.

Nine of 175 sealed cases match the complete output from both references:
all nine replace level metadata and six replace the rules file.
This flag excludes older layouts, already-current filefix versions, nonmetadata files,
region files and interrupted filefixes.

### Virtual level metadata split

`--filefix-split-level-slice` covers a separate metadata-only shape: a
4770 or 4771 `level.dat`, optionally with a typed old backup and empty
global data directories. The 4771 step prepares difficulty, weather,
trader, scheduled events and dragon fight tags. The 4772 step removes
the prepared saved fields from the level and writes their typed
replacements, including per-dimension borders. The Nether border
centres are divided by eight. At these versions world generation
settings move without an older dimension upgrade.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --filefix-split-level-slice --probe filefix --gate observe --report target/filefix-split-level.json
```

Four more sealed cases match both references in full: `bare-4771`
moves boss events and three other cases move raw world generation
settings. With the post-layout and split flags, 13 of 175 filefix cases match.
The split rejects stamp-only cases, pre-existing sidecars, other layouts
and all region files. It produces only a virtual tree and does not open,
stage or change an actual world.

### Virtual legacy level metadata

`--filefix-legacy-level-slice` takes metadata-only 2230–2549 and 2730–4769 worlds,
plus typed stock flat worlds from 1519 onward before 2550. It runs them
through the version-gated feature flag, End fight, border, spawn, game
rule and clock fixes, then uses the later typed metadata split. It also handles
literal boss labels, stock noise world generation settings and the
typed `level.dat_old` fallback when the primary file is missing.
Before 2550 it rebuilds stock presets from the old seed and generator
fields, and converts typed old dragon, boss player and trader UUIDs
when the source version requires it. The flat subset accepts typed
layers, stock biomes and village/stronghold options. It adds the
historical 64-block air layer and writes modern structure placements
without losing Nether or End seeds. For 1343–1451 it also accepts
the stock v2 numeric and v3 named text forms for a bounded table of
blocks, their old metadata variants, biomes and village/stronghold
options. Stock buffet level metadata from 1343–2549 also accepts
simple strict JSON before 1506 and typed settings afterward: fixed
or layered biome sources and stock surface/cave/floating-island
setup. Other textual schemas, versions 2550–2729, checkerboard buffet
and custom dimensions are outside the slice.
A raw world generation tag is preserved, with its original read
diagnostic when the historical codec attempted to read it as a map.
Custom or incomplete dimension maps and region conversion are outside
this profile.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --filefix-legacy-level-slice --probe filefix --gate observe --report target/filefix-legacy-level.json
```

Both the legacy and split profiles can extract a plain saved player.
A typed UUID becomes `singleplayer_uuid`; a pre-2514 nonzero long
pair first becomes four ints. Without a UUID, the virtual tree receives
the nil player's typed scalar state, including the versioned fall
distance and empty equipment defaults. Stock inline respawn points
and the later typed `respawn` position are normalized to the saved
dimension, yaw and pitch at their original version boundaries. This
adds no sealed fixture count. Inventories, equipped items, entities,
custom respawn dimensions and malformed player tags remain unimplemented.

The legacy profile also moves recognized top-level global saved data:
maps (keeping leading zeros), the map counter, command storage,
scoreboards, stopwatches and random sequences. The virtual tree keeps
each file's existing NBT and data version. Nonmatching map or command
storage names stay in place. Dimension data, regions, and other
auxiliary paths are not accepted by this path slice.

An ordinary 1343–1518 default world without an embedded player is also
supported. In a complete virtual input tree with no regions, recognized
typed obsolete stock start sidecars can be omitted after the metadata
migration. The original has no chunks to receive these starts. This
is not safe to infer from a partial listing of a real world: with
regions present, the fix requires reading Anvil sectors and compressed
NBT, the 1493 chunk conversion, and migration of starts and references.

Fifteen more sealed cases match both full references: `buffet-1343`, `legacy-structures-no-chunks-1343`,
`flat-1343`, `flat-1519`, `bare-2230`, `bare-2730`, `bare-4189`, `little-4189`,
`only-old-4189`, three raw 4189 world generation settings, `hardcore-4189`,
`player-unversioned-4189` and `names-4189`. With all three virtual
metadata profiles, 28 of 175 filefix cases match.

### Generated template directory rename

The same virtual metadata profiles also cover an ordinary pre-4773
`generated/<namespace>/structures` tree. The directory, nested
templates and empty child directories move to `structure` without
rewriting any file. Existing singular targets in the same namespace
refuse this success-only profile. At 4773 or later there is no rename.

The pinned corpus has no standalone successful template rename:
three cases also need region and storage moves, and the fourth has
a conflicting destination. This slice adds no sealed filefix matches.

The legacy virtual profile also accepts a 4189 metadata-only world with
exactly the two known stale scratch files under `filefix/`. It drops them
from the modeled tree only, and refuses any resume marker, directory entries,
or additional files in this scratch profile. No real file is removed.

### Interrupted stock region layout

With `--filefix-legacy-level-slice`, an interrupted layout can resume in
the virtual Linux oracle. The input has an old primary level, a prepared
new level, and stock Overworld moves in `filefix/upgrade_in_progress.json`.
Existing staged region data wins; absent targets take the old region
contents if the staged parent already exists. Without that parent, the
oracle reports the abort and keeps the original level and regions. Strict
JSON structural refusals preserve the staged tree. The returned level gets
the current version stamp; the staged `level.dat` is shown as stored.

Seven additional sealed cases match both axes (36 of 175 with all three
profiles). This is not physical file migration or cold rescue-journal
replay. Lenient or truncated marker syntax, non-stock paths, explicit
empty folders, non-hardlink filesystems, and format/transport variants
outside the typed or short-text region fixtures remain unsupported.
