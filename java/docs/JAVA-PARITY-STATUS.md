# Parity status

The target is the pinned original Calcite at `2246d8100a78d9ab7784a3907e5d95fb0e051c80`.
Functional equivalence comes first. Performance is a later, separately measured target.

## What the percentage means

Use the percentage of the published, sealed cases that match the **original Calcite
adapter**, including its platform-specific cases in the total. The baseline without local assets is **4,065 / 85,976 (4.73%)**. With an
explicit [locally generated registry export](JAVA-REGISTRIES-ORACLE.md), the
result is **4,232 / 85,976 (4.92%)**, with 81,363 unimplemented and 381 Windows
cases unverified on Linux. The export is not shipped. The suite does not represent a known fraction of the
server's code or functionality. This count includes 265 published legacy inputs that all return no chunk; excluding that group leaves 3,800 matches. The [corrected supplemental corpus](JAVA-CHUNK-NBT-ORACLE.md) is verified separately, not added to this total. The published Vanilla axis matches 4,061 without the export or 4,228 with it, with four documented deep SNBT discrepancies against original Calcite. Java/Vanilla and Java/Calcite are distinct comparisons.

Run the [full replay inventory](JAVA-ORACLE.md#full-parity-inventory) for the latest
counts. A result marked not run, unsupported, native error, platform-excluded or
unimplemented does not count as a match, even if the implemented slice passes.

## What must run end-to-end

| Release gate | Status |
| --- | --- |
| Authenticated client can join, remain in Play and disconnect cleanly | Initial encrypted transcripts and bounded Play handoff are verified in isolation. A loopback test covers the first persisted chunk, movement into a new chunk, view changes and owner-side cleanup. A separate loopback test persists and reconnects one player while another stays active. An encrypted fixture also admits a saved player in the correct Anvil-backed realm. Both generated vanilla registry variants install in the official loader, which also decodes the 22 initial Play packets against the actual registry IDs. Default server does not admit players. |
| Server streams its world, tracks normal play and persists/reopens equivalent state | Independent Anvil reads, recorded chunk batches, movements and digging pass. The live world session and complete simulation/persistence are unverified. |
| World generation, dimensions, light and saves agree across a pinned seed/edit/restart corpus | All 210 published biome and climate cases match both references; all 35 original block-light and skylight fixtures pass both references. Controlled Play tests break and place ordinary blocks, then reopen an Anvil fixture including neighboring light and an explicit save plan; this is not a live-world save test. Full procedural generation, live scheduling and complete saves are unverified. |
| Supported Calcite plugins run with equivalent state and callbacks on the real server | Selected ABI paths have exact fixtures. Direct native/Wasm parity and live server dispatch are unverified. |
| Full recorded oracle gate passes on required platforms | Incomplete; see the denominator above. This gate alone would not certify a live server. |
| Equivalent functional builds meet or exceed original throughput and tail latency | Deferred until the functional gates pass. |

A fixture run is useful progress but does not close a release gate. The count of
verified full release gates is therefore **0 of 6** in this snapshot; this count is not
a weighted estimate of engineering effort remaining.
