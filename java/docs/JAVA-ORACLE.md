# Java build and deterministic checks

The port uses JDK 21. Maven provides the conventional build; the Bash build
uses only the JDK and standard shell tools and can run without network access.

```sh
mvn -B verify
./build.sh test
./build.sh package
python3 tools/smoke_server.py target/jdk-build/calcite-java.jar
```

The development server handles status and ping. Playable login fails closed;
the smoke test checks that behavior over a loopback socket and verifies clean
shutdown after 80 ticks. This is not a Minecraft login or world-join test.

## Published vanilla hashes

The oracle runner implements the length-prefixed rig v1 protocol on stdin and
stdout. It is separate from the server's main class. Use a local checkout of
upstream Calcite pinned to the precise reference revision:

```sh
git init /tmp/calcite-oracle
git -C /tmp/calcite-oracle fetch --depth=1 https://github.com/ellipog/calcite.git 2246d8100a78d9ab7784a3907e5d95fb0e051c80
git -C /tmp/calcite-oracle checkout --detach FETCH_HEAD
./build.sh build
python3 tools/score_oracle.py --upstream /tmp/calcite-oracle --implemented-only --report target/oracle-report.json
```

Use `--classes target/classes` if Maven built the classes. The Python runner
compares SHA-256 hashes of canonical response JSON and ordered binary outputs
to upstream's checked-in 26.4.1 strict-math reference. It executes the Java
adapter and does not download or run an official game JAR. The CI flag
`--implemented-only` fails when any expected case of an advertised probe
differs or is missing, while reporting the size of the complete baseline.
Omit it to require every published case: the complete gate does not pass yet.

The unit test results are separate from the published rig hashes. In
particular, movement geometry exercises 841 binary64 values from pinned
upstream fixture data; it does not count as a completed rig probe. Neither
test suite implies online authentication, gameplay parity, real-session
replay, or production readiness.

## Full parity inventory

The original Calcite adapter and published vanilla hashes are **two distinct
references**. A result can match one and differ from another. The portable
fixture manifest seals every listed case and expected-reference input against
the pinned Git source and fixes the denominator at 85,976 cases. The machine
report has a separate axis per reference, original case IDs per remaining
reason and a full-vs-slice result. Unimplemented adapters, native failures,
mismatched output hashes, skipped probes, unverified builds and
platform-specific cases never count as matches.

From the Java directory, using the previously prepared pinned checkout and
the Calx executable from commit `34c6db6258fa2dc92ddef2946e2702d3eb702c76`:

```sh
./build.sh test
python3 tools/test_parity_inventory.py
tools/build_native_reference.sh /tmp/calcite-oracle /path/to/pinned/calx /tmp/calcite-native-rig
python3 tools/parity_inventory.py --upstream /tmp/calcite-oracle \
  --native-adapter /tmp/calcite-native-rig --native-receipt /tmp/calcite-native-rig.json \
  --gate native-full --report target/parity-inventory.json
```

### Compare against the synced native source

The default profile (`--reference baseline`) remains the original
`2246d810` reference. To measure the synced native revision, use an unchanged,
detached Calcite checkout at `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1` and
select `--reference faf2c24c` in the scorer, native builder, inventory and
inventory merger:

```sh
tools/build_native_reference.sh --reference faf2c24c "$SYNCED_SOURCE" "$CALX" "$SYNCED_RIG"
python3 tools/score_oracle.py --reference faf2c24c --upstream "$SYNCED_SOURCE" --probe math
python3 tools/parity_inventory.py --reference faf2c24c --upstream "$SYNCED_SOURCE" \
  --native-adapter "$SYNCED_RIG" --native-receipt "$SYNCED_RIG.json" \
  --probe math --record-replay-inputs --gate native-slice --report target/synced-math.json
python3 tools/merge_parity_inventory.py --reference faf2c24c --upstream "$SYNCED_SOURCE" \
  --gate observe target/synced-math.json
```

Both profiles seal the same 85,976 strict-math cases and the same compiler
revision and optional game bundle. The synced profile has its own manifest
identity and native build receipt. Reports and receipts cannot be mixed across
profiles. The `--intrinsics` scorer remains baseline-only. The history sync
does not verify new behavior: in particular, the movement speed session tests,
plugin changes and opt-in world generation behavior are not established by
this corpus.

Some original probes need the official bundle only as a local data file.
If you already have the exact unmodified bundle, it may be placed in the
detached reference checkout at `oracle/jars/server-26.4.1.jar`. The inventory
checks the pinned SHA-256 before passing the local path to the native adapter.
Do not use an unpacked inner JAR or distribute the game bundle with the port.
The native adapter's local data path does not opt the Java adapter into using
the game bundle. Pass the optional inputs explicitly to expand Java replay:

```sh
python3 tools/parity_inventory.py --upstream /tmp/calcite-oracle \
  --native-adapter /tmp/calcite-native-rig --native-receipt /tmp/calcite-native-rig.json \
  --registry-snapshot "$LOCAL_REGISTRY_EXPORT" --vanilla-bundle "$LOCAL_VANILLA_BUNDLE" \
  --surface-assets "$LOCAL_GENERATED_SURFACE_EXPORT" --carver-assets "$LOCAL_CARVER_EXPORT" \
  --structure-assets "$LOCAL_STRUCTURE_EXPORT" \
  --gate native-full --report target/parity-inventory-assets.json
```

The [registry export](JAVA-REGISTRIES-ORACLE.md),
[game bundle](JAVA-ENVIRONMENT-ORACLE.md), and
[material graph export](JAVA-SURFACE-MATERIALS.md) may be supplied independently. The [carver export](JAVA-CARVERS.md) also requires the material graph export. The [structure export](JAVA-STRUCTURES-SEALED-RESULT.md) requires both the surface export and official bundle. With
an input omitted, its probe is unadvertised and its cases are still in the
denominator. The [parity status matrix](JAVA-PARITY-STATUS.md) lists outcomes
for each option. Windows-only cases remain unverified on Linux.

Use `--experimental-command-parse`, `--experimental-block-entity`,
`--experimental-world-folder`, `--items-stock-slice` and
`--features-stock-slice "$LOCAL_FEATURE_FACTS"` to measure those detached
probes. The [feature slice](JAVA-PLACED-FEATURES.md) also requires the surface
and carver exports, the block entity probe requires the official bundle, and
the world folder option supports non-link traces on Windows; links require Linux. Unported cases remain in the denominator.
These flags are for the framed oracle, not the server.
`--filefix-post-layout-slice` opts in to the [virtual metadata-only filefix](JAVA-WORLD-FOLDER-ORACLE.md#virtual-post-layout-filefix).
`--filefix-split-level-slice` opts in to the earlier [4770–4771 metadata split](JAVA-WORLD-FOLDER-ORACLE.md#virtual-level-metadata-split).
`--filefix-legacy-level-slice` opts in to [stock legacy metadata packing](JAVA-WORLD-FOLDER-ORACLE.md#virtual-legacy-level-metadata).
`--density-direct-slice` opts in to the separate
[single-root gradient, distance, axis slice and marker replay](JAVA-TERRAIN-DENSITY.md#framed-direct-density-slice).
`--density-unary-slice` opts in to [stock unary replay](JAVA-TERRAIN-DENSITY.md#unary-density-slice).
`--density-arithmetic-slice` opts in to [stock arithmetic and clamp replay](JAVA-TERRAIN-DENSITY.md#arithmetic-density-slice).
`--density-rounding-slice` opts in to [stock rounding replay](JAVA-TERRAIN-DENSITY.md#rounding-density-slice).
`--density-power-slice` opts in to [stock power replay](JAVA-TERRAIN-DENSITY.md#power-density-slice).
`--density-selector-slice` opts in to [stock selector replay](JAVA-TERRAIN-DENSITY.md#selector-density-slice).
`--density-noise-slice` opts in to [stock named noise and shift replay](JAVA-TERRAIN-DENSITY.md#named-noise-and-shift-slice).
`--density-blended-slice` opts in to [old blended noise and base terrain replay](JAVA-TERRAIN-DENSITY.md#old-blended-noise-slice).

### Detached text component slice

`--text-literal-slice` enables detached `text` v1 for JSON and SNBT literal
strings and ordinary styled components, including atlas sprites, player
heads with standalone name/UUID profiles, and keybind names. It writes valid
stock selectors, scores, and NBT contents with a validated entity, block or
storage source. A selector contributes its literal pattern to plain text;
scores and NBT contribute nothing until command-time resolution, which this
probe does not perform. With `--vanilla-bundle` it also supports translations
with textual arguments against the verified English asset, including fallback
and positional substitution. Numeric or boolean translation arguments, actions,
hover content, profile properties or lookup, and selector/NBT syntax error
reporting remain outside the slice. Saved and live text paths are unchanged.

The pinned strict-math sweep matches **122 of 363** cases against both
original Calcite and the published Vanilla hashes with the bundle. Without the
bundle on the Java side it matches **116 of 363**. Tests also compare the full
stable JSON, plain text and ordered network NBT against 11 captured native rows,
including three added combinations of nested and unresolved components.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --text-literal-slice --vanilla-bundle "$VANILLA_BUNDLE" \
  --probe text --gate observe --report target/text-slice.json
```

Only translated text needs the local game asset for Java. For native comparison,
the pinned reference checkout needs the verified local server bundle as above.

### Saved-data migration slice

`--datafix-saved-slice` enables detached `datafix` v2 for SNBT compounds in
seven saved-data types, historical POI chunks and the level metadata tail from 4292.
The saved-data migrations preserve the payload's `DataVersion` and apply the rules using that version or
an explicit override. The level slice prepares metadata through 4771; it does
not extract sidecars. For custom boss events from 4289 through 4291, the slice
migrates supported literal names, including flags and text hover/click fields.
Other event fields stay intact; unchanged labels and items in hover events
remain outside this slice. Legacy structure indexes
port igloo metadata, template names, village IDs, reference counts and jigsaw
feature identifiers. An index that does not change stays outside this slice.
The POI migration moves root section lists, renames bee hives, clears stale
validity flags and filters obsolete records. Unlike saved-data files, upgraded
POI chunks receive the current data version. Version-stamp-only changes do not
count as implemented cases. Neither adapter needs a game bundle for these requests.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-saved-slice --probe datafix --gate observe --report target/datafix-slice.json
```

In the earlier `faf2c24c` replay, all 73 accepted cases matched both axes: 14 forced-chunk ticket cases,
11 raids, 7 borders, 5 random-sequence files, 3 map indexes, 16 level metadata
cases, 6 structure indexes and 11 POI chunks. A later targeted check added one
sealed boss-event case on both axes; four unaffected version boundaries remain
unsupported. It did not rerun the full inventory.
This excludes compressed binary input, pre-4292 level data, file-layout
changes and any live world migration.

### Historical flat Overworld settings slice

`--datafix-flat-worldgen-slice` adds detached SNBT `world_gen_settings`
for one typed flat Overworld, saved at data version 2832 through 4540.
It ports typed biome and block renames and the 2967 flattened structure
settings. It does not change layer heights, write world files, or enable
non-flat, early, or multi-dimension conversions. Neither reference needs
a game bundle for this slice.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-flat-worldgen-slice --probe datafix --gate observe --report target/datafix-flat.json
```

All 24 accepted cases match both references, including 23 changed outputs
and one unchanged output, with 1,677 cases still unimplemented. Running
both datafix flags together matches 64 of 1,701 cases on each axis.

### Legacy world presets slice

`--datafix-legacy-worldgen-slice` rebuilds the three stock dimensions
from old non-flat world settings saved at data versions 1519–2549.
It carries the seed and feature/chest flags into the upgraded settings,
including amplified, large-biome, customized, debug and default/fallback
presets. The typed stock buffet subset covers fixed or layered biome
sources, surface/cave/floating-island generators, and stock defaults.
It does not write a save or generate terrain. Flat, checkerboard,
non-string biome lists and already-structured dimensions are outside
this slice.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-legacy-worldgen-slice --probe datafix --gate observe --report target/datafix-legacy-worldgen.json
```

Both references match 32 actual migrations, including four stock buffet
cases. Neither needs the local game
bundle. The post-2832 flat settings flag still matches its same 24 inputs;
with all seven datafix flags, 215 of 1,701 cases match and 1,486 remain
unimplemented.

### Typed noise world settings slice

`--datafix-noise-worldgen-slice` upgrades typed noise settings saved at
data versions 2558–4540. It ports historical biome names, the layered
Overworld conversion, stock multi-noise presets, and the supported
inline noise settings' block/structure fields. All dimensions must be
stock, fully readable noise generators. Unknown dimension/source types,
mixed flat/noise settings, inline multi-noise biome lists and unchanged
results stay unimplemented. It does not generate terrain or write saves.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-noise-worldgen-slice --probe datafix --gate observe --report target/datafix-noise-worldgen.json
```

Both references match 23 additional changed world settings cases without
the local game bundle. All eight datafix flags together match 238 of 1,701
cases, with 1,463 still unimplemented.

### Historical structure palette slice

`--datafix-structure-palette-slice` upgrades typed SNBT structure palettes
from data versions 1519 through 5005. It preserves the template layout and
the saved `DataVersion` while porting block names and properties, including
walls, jigsaw orientation, redstone wire and cauldrons. In templates from
2700 through 5005 it also upgrades the leading block name in a typed
`minecraft:jigsaw` block entity's `final_state` string. Its property and
SNBT suffixes and other fields stay intact. The adapter only reports success
if a palette or jigsaw record changes. Entity records, other block-entity
NBT, earlier numeric states and unchanged inputs remain outside the slice.
This probe does not read or write live saves.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-structure-palette-slice --probe datafix --gate observe --report target/datafix-palette.json
```

A targeted run against synced Calcite `faf2c24c` and the sealed Vanilla
hashes retained the 26 previously matched palettes and added all 18
generated jigsaw templates. The 20 other jigsaw-bearing templates checked
still fall outside the slice. Neither adapter needs a local server bundle
for these requests. This run did not update the full datafix inventory
or overall parity percentage.

### Historical player progress slice

`--datafix-progress-slice` upgrades strict JSON statistics from versions
2700–5011 and advancements from versions 2700–4768. It applies stock ID
renames and namespacing to typed groups and criteria, including Minecraft's
signed 32-bit counters. Unknown groups and malformed typed members are
left alone. Pre-2700 files, collisions that make the reference reject an
advancement, and inputs with no actual migration remain unimplemented.
Nothing is read from or written to a player's live save.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-progress-slice --probe datafix --gate observe --report target/datafix-progress.json
```

Both references match 28 actual migrations: 20 of 40 statistics cases and
eight of 35 advancement cases. Neither needs a local server bundle for
this slice. All four datafix flags together match 118 of 1,701 cases and
leave the other 1,583 unimplemented.

The separate `--datafix-legacy-progress-slice` covers data versions
1343–2699. It groups old flat statistics at 1451.6 and applies the pinned
block, item, entity, biome, custom-stat and advancement ID renames.
Already-grouped statistics with missing version metadata are not treated
as old flat counters. The versioned table can be regenerated without
downloading any files:

```sh
python3 tools/extract-legacy-progress.py --upstream "$PINNED_UPSTREAM" \
  --output src/main/resources/calcite/oracle/progress-legacy-26.4.1.tsv
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-legacy-progress-slice --probe datafix --gate observe --report target/datafix-legacy-progress.json
```

Both reference axes match 23 older migrations: 11 statistics files and
12 advancement files. Together the five datafix flags match 141 of
1,701 cases, with 1,560 still unimplemented.

### Historical scoreboard slice

`--datafix-scoreboard-slice` reads detached scoreboard SNBT from before
data version 5125. It upgrades old statistic criteria, display slots,
objective render types and supported literal labels. Literal hover text
and stock URL or command label fields are converted as data; no actions
are executed. Unsupported text, conflicting slots and unchanged inputs
remain outside this slice.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-scoreboard-slice --probe datafix --gate observe --report target/datafix-scoreboard.json
```

All 42 changed scoreboard fixtures match both references. The other 13
scoreboard cases are six unchanged inputs and seven reference rejections.
Neither reference needs the local game bundle. With all six datafix
flags, 183 of 1,701 cases match and 1,518 remain unimplemented.

### Historical map marker slice

`--datafix-map-data-slice` upgrades old map dimensions, banner and
frame positions and fields, and supported literal banner labels. The
typed NBT migration preserves the saved version and unrelated map data.
Its framing accepts only SNBT and only counts a changed map; live save
loading and other banner text forms remain outside this slice.

```sh
python3 tools/parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --native-adapter "$NATIVE_ADAPTER" --native-receipt "$NATIVE_RECEIPT" \
  --datafix-map-data-slice --probe datafix --gate observe --report target/datafix-map-data.json
```

Both references match all 12 changed map cases without a local game
bundle. The other 12 map cases are unchanged. All nine datafix flags
together match 272 of 1,701 cases and leave 1,429 unimplemented.


The build checks the exact source revision, tracked cleanliness, and the
compiler's version; the receipt binds the released adapter target to a
binary SHA-256. The harness compares canonical result JSON plus blob bytes as a single hash.
The Vanilla axis normalizes compounds only in the three published unordered
registry-content cases, sorting names by their raw encoded modified UTF-8
bytes. Registry entries, arrays, and list elements remain in order. The
original Calcite axis never normalizes blobs: output that differs only in
compound order can pass the Vanilla axis and still be a native byte mismatch. It runs only these local adapters and does
not launch a game server, accept a EULA, download a Minecraft bundle or run
session authentication. Cases requiring an unavailable local bundle appear
as native errors instead of fabricated equivalence.

The default `vanilla-full` and explicit `native-full` gates require every
sealed case to match, not merely the implemented cases. A filtered
`--probe collections` pass therefore **cannot pass a full gate**. To inspect
a partial implementation use `--gate observe`, or opt into a deliberately
partial `vanilla-slice` or `native-slice` CI check (the latter requires a receipt).
Without an explicit probe selection, slice gates cover the probes Java
advertises at the pinned versions. With `--probe`, each requested probe must
be implemented for its slice gate to pass; `--native-probe` can explicitly
narrow the native gate only.
Platform-specific exclusions are omitted only from the local slice gate;
they still block the complete gate.
Use `--progress` for classified-case counts on stderr during long local replays; it does not influence matching or check results. Report object keys are sorted
so adapter hello fields cannot change the report bytes between equivalent runs.

An unmet gate exits 1; invalid setup, corrupted reference files or rig
protocol failure exits 2. Even full success here would establish recorded
oracle coverage only, not full playable server, plugin or performance parity.

### Cross-platform evidence

The [Linux and native Windows quick check](JAVA-CROSS-PLATFORM-ORACLE.md)
builds matching local inputs for the two report producers.

To check Linux and Windows together, use `--record-replay-inputs` when
producing each report. Replay the same compiled Java class/resource tree and
local inputs on both systems, with a separately receipt-verified original
adapter for each. Then run:

```sh
python3 tools/test_merge_parity_inventory.py
python3 tools/merge_parity_inventory.py --upstream "$PINNED_UPSTREAM" \
  --gate native-full linux-report.json windows-report.json
```

For a single operating system, `--single-platform-inventory` joins
disjoint probe reports without collapsing the per-case failure reasons or
platform exclusions. Every sealed probe must be present exactly once, with
the same recorded inputs and verified native receipt. The isolated structures
shard can use `--cases-per-session`; the joined inventory retains that setting
for structures only. It only reports observations; use the cross-platform
merger above for parity gates.

The merge counts a portable case only when both systems show a match, and
a system-specific case only on its sealed system. It does not count an
exclusion, an unselected probe or missing native evidence as a match. A
failed replay on a required system cannot be hidden by a passing repeat.
Reports must have identical Java inputs and opt-in flags; keep incompatible
profiles, including Linux-only opt-ins, separate. Same-system shards must
also match the selected Java launcher hash, the VM version, architecture
and configuration observed in Hello, and the Java option environment.
Reports selecting structures must agree on its session size, including whether
batching was used at all. This does not restrict shards for other probes.
Leave `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS` and `_JAVA_OPTIONS` unset or
empty for recorded replay. These settings are fingerprinted without
recording their contents. A launcher may itself be a wrapper: hashing it
does not verify an entire JDK installation or the settings of an external
process it invokes. Older reports lacking this runtime record may stand
alone for a system but cannot be combined into same-system shards.
Use `--gate observe` for per-platform progress without claiming success.
This checks report consistency,
not the authenticity of reports supplied by someone else. It checks each
native result against that system's original adapter, not whether the two
original binaries themselves return identical bytes across systems.

## Distribution provenance

The JAR includes the original MIT copyright and a data provenance notice
under `META-INF/`. The upstream source tree also has its own license, notice
and third-party notices; preserve them when distributing the fork. Java
resources mostly come from pinned public Calcite tables. The numeric chunk
classification table additionally references official block-tag memberships
and a biome index; its generator checks the original bundle hash from
upstream's `oracle/versions.json`. The finished artifact does not include
the original Minecraft files, game JAR or other game assets. Maven build
plugins are not bundled into the running JAR.

## Exact session capture checks

The upstream session bot writes a binary `SCENARIO.bin` capture. Each record
has a state byte, a signed big-endian 32-bit length, and that many bytes of
clientbound packet body (including the VarInt ID). State 255 represents a UTF-8
step or event marker instead. Compare two captures from the same scenario,
seed and configuration, keeping each side's build revision with the capture:

```sh
python3 tools/test_replay_session.py
python3 tools/replay_session.py compare /path/to/original.bin /path/to/java.bin
```

This is an **exact ordered comparison**, not a port of upstream's normalized
`sessiondiff.calx`: it makes no timing, unordered collection or dynamic-field
exceptions. It reports the first differing record, state, ID, step and byte
offset, plus packet-body hashes instead of packet contents. Exit 1 means a
different or incomplete capture; exit 2 means malformed input or a capture
failure. Both files are checked for timeout and undecodable markers even
after the first difference. An exact match only describes the records
present: the binary format has no completion footer or seed metadata, so
retain the scenario, seed and successful recorder exit alongside the logs.

To record Java's bounded Status scenario with the same localhost handshake,
status request and fixed ping nonce as `src/rig/session.calx`, start the
packaged development server on loopback and use its announced port:

```sh
python3 tools/replay_session.py status PORT target/java-status.bin
python3 tools/replay_session.py compare /path/to/original-status.bin target/java-status.bin
```

The development listener's status metadata is intentionally different;
the comparison shows that difference rather than adjusting or dropping it.
This recorder does not log in, start a world, modify a save, or replay scripted
Play actions. To compare full gameplay sessions, use captures made by the
upstream bot and keep the full oracle and live-server release gates separate.
