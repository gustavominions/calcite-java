# Parity status

The default original Calcite reference is `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
The separately pinned synced reference is `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`.
Functional equivalence comes first. Performance is a later, separately measured target.

### Current source-history port: native `0a957126`

The native source-history audit after the sync from `6dcf75e8` is kept
in [the 112-revision delta ledger](upstream/0a957126-delta.json).
Run `python3 java/tools/port-status.py` (or `--json`) from the repository
root for its current verified counts. Add `--pending` for the list of
remaining native revision IDs and subjects. A partial revision has some
functional evidence but still has unported behavior. The percentage of
revisions with evidence is not a completed-port percentage, and the
distinct affected Calx paths are not missing Java files. The historical
sealed-case ledger below is a separate measurement from an older
native reference. Neither metric alone proves stock client playability
or whole-server performance.

### Datapack function checkpoint, `2cf517a49`

The server now loads world-pack functions and tags, expands compound macros,
and connects function schedules to the world tick and checkpoint writer.
The game-loop command source currently handles functions, schedules, game
rules, basic time edits and weather. Other console commands, block-backed
macro arguments, full command result propagation and reload parity remain open.

On Windows, all main and test Java sources compiled with `--release 21`.
The focused function and scheduled-tick tests passed. A standalone sweep
without optional fixture arguments ran 538 test classes, with 399 passing,
73 returning the optional-skip code and 66 failing. The same 66 also failed
with the pre-checkpoint versions of the changed classes overlaid. Some require
external arguments or platform privileges, while others assert older supported
scopes or report actual mismatches. These failures still need triage.

No full native parity replay or authenticated two-client acceptance run was
completed at this revision. The previous five-probe result is not a whole-port
percentage. The full 100% gate remains open.

## What the percentage means

Use the percentage of the published, sealed cases that match the **original Calcite
adapter**, including its platform-specific cases in the total. The optional
inputs are supplied explicitly and never shipped in the JAR.

### Complete Calcite case coverage across checkpoints, through `64ae0ce6`

All **85,976 of 85,976** sealed input IDs have passing evidence against
the pinned original Calcite reference `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`.
The deduplicated total is 85,059 historical Windows matches, 420
Linux-exclusive matches, 399 newly verified portable Windows storage
matches, 95 targeted feature matches, one targeted packs match, and
two text cases verified in the explicit Calx text profile. Feature
checks compare the native result and the matching sealed Vanilla digest.

The separate Vanilla evidence count is **85,972 of 85,976** using
the default Vanilla text profile. The remaining four are the documented
deep-SNBT reference differences, not hidden skips. A matching case in
one text profile does not imply a match in the other profile.

This is a coverage ledger assembled across revisions, with no duplicate
case IDs. It is not a same-build, same-profile cross-platform full gate
result. The code still needs that full replay and a real client play/save/
restart acceptance run before claiming total server equivalence.

### Windows storage verification and case coverage through `1d151b1`

The [native Windows job at `53c399f0`](https://github.com/gustavominions/calcite-java/actions/runs/50679231791)
matched all 780 selected Windows cases against the verified `faf2c24c`
Calx adapter and the sealed Vanilla hashes: 381 allow-list, 175 filefix,
and 224 world-folder. The count below only adds the 399 storage cases
that the historical Windows report did not implement.

A deduplicated case ledger combines the historical 40-probe Windows
report, the Linux-exclusive replay, the new Windows storage evidence,
and focused features and packs replays through `1d151b1`.

| Evidence | Original Calcite | Published Vanilla |
| --- | ---: | ---: |
| Matches in the historical Windows report | 85,059 | 85,057 |
| Linux-exclusive matches not in that report | 420 | 420 |
| Newly verified Windows storage matches | 399 | 399 |
| Additional distinct features and packs matches | 65 | 65 |
| Distinct case IDs with passing evidence | **85,943 / 85,976** | **85,941 / 85,976** |

This is approximately **99.96% case coverage against Calcite** across
source revisions. It is not a fresh 40-probe run on one integrated build
or a certificate of full live server parity. Two text inputs deliberately
differ between the upstream references; a byte match under one decoding
profile is not evidence of a match under another.

### Text decoding profiles

With `--text-literal-slice` and `--vanilla-bundle`, the default text oracle
retains unpaired UTF-16 surrogates as Vanilla does. Add `--text-calx-utf8` to
read lenient JSON component strings and keys as Calx does: unmatched halves
become U+FFFD before component and NBT encoding. Valid pairs remain intact.
The setting affects only the text probe. It is reported by the adapter and
verified at replay and merge time.

The two profiles intentionally disagree on the upstream lone-surrogate
cases. Each run still reports both comparison axes against the unchanged
references. Do not merge shards from different text profiles or treat the
result of two separate runs as one configuration's score.

### Cross-platform coverage checkpoint, `0309a9df9`

For the sealed 26.4.1 strict-math inventory, the Windows report supplied
85,059 original-reference matches and 85,057 published Vanilla matches.
A Linux run built the same source revision with JDK 21 and replayed
`allow_list`, `filefix`, `packs`, and `world_folder` against a
receipt-verified `faf2c24c` Calx build and the published Vanilla hashes.

| Count | Original Calcite | Published Vanilla |
| --- | ---: | ---: |
| Inputs matched in the Windows report | 85,059 | 85,057 |
| Linux-exclusive inputs matched on both axes | 420 | 420 |
| Distinct case IDs covered | **85,479 / 85,976 (99.42%)** | **85,477 / 85,976 (99.42%)** |

The added IDs comprise 379 allow-list, 34 world-folder, and seven packs
cases. Linux also matched 399 portable storage cases (175 filefix and
224 world-folder) that were unimplemented in that Windows report.
The table excludes those 399 because they are not yet verified on
Windows. This is a source-revision case count, not a formal merged
gate on identical compiled Java bytes; it does not certify live server
parity, and it does not measure subsequent commits.

### Full Linux replay at `42ae7411` (synced reference)

The sealed 26.4.1 strict-math inventory covers all 40 probes on Linux
at Java revision `42ae741125379fc7d5e439de82a5fdfe55347f87`. The
original axis used the verified `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`
native build. The Vanilla axis uses published hashes, not a fresh
Vanilla process. This is a snapshot, not a measurement of the current tip.

| Result | Original Calcite (synced) | Published Vanilla |
| --- | ---: | ---: |
| Exact matches | **81,861 / 85,976 (95.2138%)** | 81,857 / 85,976 |
| Java unimplemented | 3,730 | 3,730 |
| Windows cases not run on Linux | 385 | 385 |
| Mismatches | 0 | 4 |

Ten disjoint Linux shards were merged using the same probe manifest,
reference identity, Java build, flags and assets. The merged JSON
SHA-256 is `ec2a77ea15478af684688421717b074b64c6b46d1430a8569c2a917ed4113b04`.
The run supplied registry, official bundle, surface, carver, structure
and feature-facts inputs. It enabled command syntax, stock items,
block entity, world folder, stock features, literal text, directory
packs; direct/unary/arithmetic/rounding/power/selector/noise/blended
density; saved/flat-worldgen/structure-palette/progress/legacy-progress/
scoreboard/legacy-worldgen/noise-worldgen/map-data datafix; and
post-layout/split-level/legacy-level filefix. The four recorded Vanilla
differences remain the documented deep SNBT cases.

Without the 74,813 command syntax cases, **7,048 / 11,163 (63.14%)**
match original Calcite. Neither percentage measures playable
server completeness. Neither full reference axis is complete. Keep
this synced report separate from the prior baseline below.

### Full Linux replay at `41f8fb72`

The complete 40-probe replay of Java revision
`41f8fb72e57d169b469b6946b5c0d385d2552b2d` used the sealed 26.4.1 strict-math
corpus and a verified native build receipt. This is a recorded result for
that revision and those inputs, not a measurement of the current tip.

| Result | Original Calcite | Published Vanilla |
| --- | ---: | ---: |
| Exact matches | **81,451 / 85,976 (94.7369%)** | 81,447 / 85,976 |
| Java unimplemented | 4,144 | 4,144 |
| Windows cases not run on Linux | 381 | 381 |
| Mismatches | 0 | 4 |

The run supplied the registry export, official bundle, surface, carver,
structure and feature-facts exports explicitly. It opted into command
syntax, stock items, block entity, world folder, stock features, literal
text, the direct/unary/arithmetic/rounding/power/selector density slices,
and the saved-data/flat-worldgen/structure-palette/progress datafix slices.
The four published Vanilla differences are the documented deep SNBT cases.

The 74,813 command syntax cases all match, but they do not execute commands.
Without them, **6,638 of 11,163 cases (59.46%)** match original Calcite.
Neither percentage measures how much of a playable server is complete.
The full reference gates remain incomplete.

### Earlier default-only comparisons

These input comparisons are from an earlier baseline with no experimental
flags, not the full replay above.

| Inputs | Original Calcite | Published Vanilla |
| --- | ---: | ---: |
| No local assets | 4,250 / 85,976 (4.94%) | 4,246 / 85,976 |
| [Registry export](JAVA-REGISTRIES-ORACLE.md) only | 4,417 / 85,976 (5.14%) | 4,413 / 85,976 |
| [Official bundle](JAVA-ENVIRONMENT-ORACLE.md) only | 4,342 / 85,976 (5.05%) | 4,338 / 85,976 |
| Registry export and official bundle | 4,509 / 85,976 (5.24%) | 4,505 / 85,976 |
| [Surface export](JAVA-SURFACE-MATERIALS.md) only | 4,496 / 85,976 (5.23%) | 4,492 / 85,976 |
| Registry export, bundle and surface export | 4,755 / 85,976 (5.53%) | 4,751 / 85,976 |
| Surface and [carver exports](JAVA-CARVERS.md) only | 4,723 / 85,976 (5.49%) | 4,719 / 85,976 |
| Registry, bundle, surface and [carver export](JAVA-CARVERS.md) | 4,982 / 85,976 (5.79%) | 4,978 / 85,976 |
| All five, including the [structure export](JAVA-STRUCTURES-SEALED-RESULT.md) | 5,071 / 85,976 (5.90%) | 5,067 / 85,976 |

With all five local inputs but no experimental flags, 80,524 cases are
unimplemented and 381 Windows cases are unverified on Linux. There are
four documented deep SNBT differences in the published Vanilla comparison,
while the same cases match original Calcite. The count includes 265
published legacy inputs that all return no chunk; the
[corrected supplemental corpus](JAVA-CHUNK-NBT-ORACLE.md) is verified
separately.

The off-by-default probes are detached. The [item projection](JAVA-STOCK-ITEMS-ORACLE.md)
matched 462 of 1,155 in the full replay; it does not enable live inventory actions.
The [block entity save probe](JAVA-BLOCK-ENTITY-SAVE-SLICE.md) matched all 348 with
the official bundle; it does not enable ticking, placement or packet dispatch.
The [world-folder probe](JAVA-WORLD-FOLDER-ORACLE.md) matched all 258 Linux
cases in memory; it does not activate real save migrations or verify Windows.

Run the [full replay inventory](JAVA-ORACLE.md#full-parity-inventory) for the latest
counts. A result marked not run, unsupported, native error, platform-excluded or
unimplemented does not count as a match, even if the implemented slice passes.

## What must run end-to-end

| Release gate | Status |
| --- | --- |
| Authenticated client can join, remain in Play and disconnect cleanly | Initial encrypted transcripts and bounded Play handoff are verified in isolation. A loopback test covers the first persisted chunk, movement into a new chunk, view changes and owner-side cleanup. A separate loopback test persists and reconnects one player while another stays active. An encrypted fixture also admits a saved player in the correct Anvil-backed realm. Both generated vanilla registry variants install in the official loader, which also decodes the 22 initial Play packets against the actual registry IDs. A separate encrypted, same-connection fixture changes saved realms and waits for the correct target teleport acknowledgment before streaming. Two fixture peers can also change saved realms simultaneously with independent acknowledgements. A separate same-connection fixture saves the new dimension and authoritative pose, then rejoins through a fresh lock and socket. The [ticket-preserving realm handoff](JAVA-DISTANCE-REALM-HANDOFF.md) and [registry reentry](JAVA-DISTANCE-REGISTRY-REENTRY.md) also pass local encrypted fixtures. An [ordinary saved-world respawn fixture](JAVA-ORDINARY-SAVED-RESPAWN.md) also retains the authenticated identity and fences chunks behind the new teleport acknowledgement. In the [same-dimension fixture](JAVA-SAME-REALM-SAVED-RESPAWN.md), the new owner waits for both the new teleport and the earlier chunk-batch acknowledgement in either order. A [saved-bed fixture](JAVA-SAVED-BED-RESPAWN.md) also checks the original safe landing and blocked-bed fallback on encrypted local TCP. An explicit [saved anchor fixture](JAVA-SAVED-ANCHOR-RESPAWN.md) reproduces the verified Nether landing, one charge decrement and blocked-anchor fallback. An [explicit forced-position fixture](JAVA-SAVED-FORCED-RESPAWN.md) verifies saved facing, original vertical offset and obstruction fallback. An explicit [Play liveness fixture](JAVA-SAVED-PLAY-LIVENESS.md) also delivers the original disconnect on a wrong keepalive echo or deadline and cleans up without interrupting the other peer. An explicit [on-foot pose fixture](JAVA-SAVED-ON-FOOT-POSE.md) verifies crouching under a saved slab, rejection of standing under it, and standing after exiting without disrupting a second peer. The default server does not admit players. |
| Server streams its world, tracks normal play and persists/reopens equivalent state | Independent Anvil reads, recorded chunk batches, movements and digging pass. Two separate Java processes also reproduce saved pose, block and light under the explicit loopback fixture. All 102 [detached chunk distance cases](JAVA-DISTANCE-ORACLE.md) match original and Vanilla, including player-ticket dispatch and pending unloads. A [bounded saved-world owner fixture](JAVA-SAVED-DISTANCE-OWNER.md) delays the first view until its ticket graph settles, then crosses a chunk boundary and drains on disconnect. The [shared-owner fixture](JAVA-SHARED-SAVED-DISTANCE.md) keeps one peer’s active holder when the other disconnects, then drains it when the last peer leaves. General live-world sessions and complete simulation/persistence are unverified. |
| World generation, dimensions, light and saves agree across a pinned seed/edit/restart corpus | All 210 published biome and climate cases match both references; all 35 original block-light and skylight fixtures pass both references. Controlled Play tests break and place ordinary blocks, then reopen an Anvil fixture including neighboring light and an explicit save plan; this is not a live-world save test. Detached final density and preliminary surface for seven built-in generators match both references across 142,590 sampled values; see [terrain density coverage](JAVA-TERRAIN-DENSITY.md). All 83 [pre-surface terrain cases](JAVA-NOISE-TERRAIN.md) match across seven built-in settings, including local aquifers, edge rejection and fluid updates. The explicit local [surface export](JAVA-SURFACE-MATERIALS.md) enables all 246 surface-rule cases, and the separate [carver export](JAVA-CARVERS.md) enables all 227 carving and retrogen cases. The official graphs are not distributed. The optional [structures probe](JAVA-STRUCTURES-SEALED-RESULT.md) matches all 89 sealed placement, ring, start and bearded cases, including stock jigsaw assemblies. Live structure scheduling, features and decoration remain incomplete. Full procedural generation, live scheduling and complete saves are unverified. |
| Supported Calcite plugins run with equivalent state and callbacks on the real server | Selected ABI paths have exact fixtures. Direct native/Wasm parity and live server dispatch are unverified. |
| Full recorded oracle gate passes on required platforms | Incomplete; see the denominator above. This gate alone would not certify a live server. |
| Equivalent functional builds meet or exceed original throughput and tail latency | Deferred until the functional gates pass. |

A fixture run is useful progress but does not close a release gate. The count of
verified full release gates is therefore **0 of 6** in this snapshot; this count is not
a weighted estimate of engineering effort remaining.
