# Parity status

The target is the pinned original Calcite at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
Functional equivalence comes first. Performance is a later, separately measured target.

## What the percentage means

Use the percentage of the published, sealed cases that match the **original Calcite
adapter**, including its platform-specific cases in the total. The optional
inputs are supplied explicitly and never shipped in the JAR.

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

Four experimental **off-by-default** flags enable detached probes.
The [command syntax parser](JAVA-COMMAND-PARSE.md) matches all 74,813 sealed cases
with its registry and bundle inputs; it does not execute commands. The
[stock item projection](JAVA-STOCK-ITEMS-ORACLE.md) matches 324 of 1,155 cases
and does not enable new live inventory actions. The [block entity save
probe](JAVA-BLOCK-ENTITY-SAVE-SLICE.md) matches all 348 sealed cases with the
official bundle supplied separately; it does not enable block entity ticking,
placement, packet dispatch, or actions from saved fields. The
[world-folder probe](JAVA-WORLD-FOLDER-ORACLE.md) matches all 258 sealed
Linux cases in an in-memory filesystem; it does not activate host paths,
real save migrations or Windows compatibility.

With all four experimental flags and all five local inputs, the aggregate is
**80,814 / 85,976 (94.00% rounded)** against original Calcite and 80,810 against
published Vanilla. The aggregate combines verified disjoint probe scopes.
4,781 cases remain unimplemented and 381 Windows cases remain unverified.
The selected command parser, block entity and world-folder slices pass both
reference gates with their applicable assets. The full gates and the selected item slice remain incomplete.
The corpus heavily weights the syntax parser. These cases do not represent a
known fraction of server functionality or engineering effort. Without the
74,813 syntax cases, 6,001 of 11,163 cases (53.76%) match original Calcite.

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
