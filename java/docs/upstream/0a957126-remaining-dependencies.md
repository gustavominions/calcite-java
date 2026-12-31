# Remaining whole-revision dependencies

Source: `java/docs/upstream/0a957126-delta.json`, audited against `java-port` at `1a64e71`; the inventory has not changed. 50 `verified_focused_behavior` + 1 `verified_existing_behavior` = **51/83 (61.45%)**. Remaining **27 partial + 5 audited_gap = 32**; these statuses describe functional revisions, not whole-server/playability percentage. 19 native-QA, 7 synced-non-Java and 3 deferred-perf entries are not in this denominator. No new closure established.

## Ordered dependency plan (32 distinct revisions, counted once)

### 1. Shared runtime / dynamic world and storage-provider ownership (8)
Native `src/server/chunk_jobs.calx`, `src/server/saving.calx`, `src/storage/held.calx`, `src/storage/store.calx`, `src/server/network.calx` and `src/plugin/abi_v1.calx`/`host.calx`. Current Java `world/ManagedProviderSaveQueue.java`, `ManagedRuntimeLease.java`, `SavedWorldStart.java`, `runtime/TicketedStockChunks.java`, `plugin/CalciteV1StorageSections.java`, `CalciteV1StorageSession.java`, `CalciteV1StorageWire.java`, `PluginHost.java`. Existing exact ordinary and isolated provider receipts do not form a general dynamic multi-world owner, 256 MiB/section-aware refused-write pipeline, all-stage reload, or current ABI world lifecycle. Complete admission, release, cancellation and ownership protocol under the existing authority first; then actual cross-source injected-fault/cold stop tests. Do not widen current gates during an isolated source-port verification.

- #1755 — provider journal compaction/retained provider-relative frames; ordinary 8 MiB rewrite proof does not close the provider case.
- #1686 — complete batched provider section/save/flush across multiple held realms, capacity and stop behavior; exact narrow six-row batch not whole.
- #1769 — active half-made provider generation/INIT_LIGHT/FULL durable transfer, reload/unload and general provider handoff; current nine-row exact managed scope not full.
- #1786 — provider backlog drain on recovery across all active worlds, latest replacement/256 MiB/section/stop; current isolated bounded aside owner only.
- #1805 — configurable native provider deadlines, CPU/wall/physical late completion and fault recovery across actual guest/worldgen providers; current trusted fixed lane not full.
- #1844 — continue all player saves on real provider death/end, with accepted owner families and global barrier; existing ordinary descriptor failure is only a bounded substitute.
- #1746 — complete custom mod arrangement, registry negotiation, runtime typed states, native/Wasm ABI callbacks, world/provider lifecycle; current stock detached/data/fixture proofs not dynamic integration.
- #1828 — use every actual plugin world's seed across live animal/slime/trial/commands/constructors; ordinary stock seed owners cannot establish plugin-world admission/seed-equivalence.

### 2. Durable journal, asynchronous save/stop and recovery composition (10)
Native `src/storage/rescue.calx`, `src/storage/region.calx`, `src/storage/regions.calx`, `src/storage/world_gen.calx`, `src/server/saving.calx`, `src/server/entity_io.calx`, `src/server/restart.calx`. Current Java `StockWorldRescue.java`, `RescueJournalPlan.java`, `RescueJournalRotation.java`, `WorldTimeFiles.java`, `LevelDatFile.java`, `SavedWorldStart.java`, `AnvilRegionFile.java`, `StockTerrainPeriodicCut.java`, `StockPoiPeriodicCut.java`. Complete the interlocking physical write intent/ack, failure retry/shutdown, named epoch transition and source-exact cold recovery behavior across *all* prescribed owners. Preserve actual earlier/no-fallback/damaged raw headers, provenance and provider policies. These cannot be closed by another healthy single-column save or encoder A/B; all-space/multi-file/cross-owner cold failure cuts are required.

- #1745 — failed rescue append continuation for all native pending file families/queue, provider and stop; existing exact ordinary retry owner incomplete.
- #1748 — native concurrent autosave generation/base/key dropping, all metadata + players + chunk ownership; current ordered union/level-only reissue not full.
- #1751 — complete native level.dat replacement/missing/unreadable + fallback/backup histories, including authorized mixed batch and absent settings generation provenance.
- #1779 — all native late-folder sync scheduling, provider and external write receipts; current ordinary same-held final sync/fence not general.
- #1795 — actual failed sync with all oversized journal/native separate saver histories and source fallback; exact scoped raw witness/archive cases not all.
- #1809 — native active and provider journal rewrite streaming/atomic publication; existing 43.2 MB bounded ordinary read/rewrite and drained prune do not close it.
- #1814 — native complete newer-chunk retention including separate saver histories, mixed level and plugin deletion/tombstones; current ordinary raw/header fixtures only.
- #1838 — native all retained unreadable oversized chunk histories through interrupted multiple-journal recovery; timed level+entity+damaged omitted-header composition still absent.
- #1839 — native failed first-start persistence including missing-settings/in-memory fallback. **Closest small ordinary revision, but the remaining behavior requires a coherent startup provenance and recovery architecture**. Existing actual first-start EADDRINUSE/obstructed settings/cold seeds do not justify guessing a seed or running after failed write. Exact owner `StockWorldInitializer.java`, `SavedWorldStart.openOrdinaryPreviousLevel`, current `storage/world_gen.calx` and startup writer; retained refusal deliberate.
- #1845 — actual hot executable/process handoff, all region descriptors disposed before journal retirement, provider and active connection adoption; current holder-child stop/restart cold proof deliberately lacks native hot handoff.

### 3. Region actor / active player/entity execution (4)
Native `src/server/network.calx`, `src/server/level.calx`, `src/world/body.calx`, `src/world/entities.calx`, `src/world/goals.calx`. Java `runtime/TicketedStockSimulation.java`, `LiveResidentMobs.java`, `LiveItemEntities.java`, `PreparedCohortService.java`, `LivePlayWorld.java`, `PlayerChunkView.java`. Complete explicit cross-region actor ownership and read barriers, suspended movement/relocation, authenticated lifecycle and actual client interactions. Existing stock held profiles are useful independent proofs, not cross-region or unloaded movement. Held ordinary profiles do not establish the wider cross-region actor ownership model; preserve existing authorization and data ownership invariants.

- #1741 — creaking cross-region TNT/player attribution (audited gap; current ordinary passive held death doesn't establish this source).
- #1773 — verified successor reaches PLAY without last save finishing, full owner lifetime/concurrent generations, not only early CONFIG ack then durable wait.
- #1775 — native mobility while pause + world unload/reload, unheld/teleported target owner (audited gap).
- #1785 — broad native matching chunk holders, pushed bodies, collision/land, multiple actor goals and target owners; selected seven-species/held neutral physical slices do not close all causal paths.

### 4. Dynamic plugin lifecycle, permissions, native ABI/client and replay (5)
Native `src/plugin/abi_v1.calx`, `host.calx`, `permissions.calx`, `service_host.calx`, `native_v1.calx`, `wasm_v1.calx`, `src/server/handoff.calx`, `link.calx`, `network.calx`, `src/storage/world_templates.calx`. Java `plugin/CalciteV1PermissionService.java`, `PluginPermissions.java`, `PluginHost.java`, `runtime/ReplayDriver.java`, `ReplayPluginRoster.java`, `ReplayWorldSnapshot.java`, `ReplayInputTape.java`, `PlayerChunkView.java`. The remaining revisions fundamentally require production authority or lifetime changes (not merely implementing wire enum values). Complete the architecture with existing trust, authentication and authorization invariants preserved; verify the actual owner with native, cold and TCP tests.

- #1752 — native active resource pack/custom block hot restart with sockets and owner state; immutable cold local replacement proof is not hot adoption.
- #1625 — actual authorized plugin world snapshot/rollback/delete coordinated with rescue; existing retained private stock cuts not broad lifecycle.
- #1824 — replay dynamic plugin world closing after arrivals (audited gap), actual native replay driver not established.
- #1796 — native plugin one-chunk resend including asynchronous light_told/light_through, guest/hot handoff; ordinary stock two authenticated peer resend/inventory proof is subset.
- #1841 — native session_op permission provider under require-trusted-plugins (audited gap); explicit no permission authority change.

### 5. Backend, platform and service parity (4)
Native `src/plugin/local_sql.calx`, `db_copy.calx`, `loader.calx`, `isolation.calx`, `native_deadline.c`, `thread_clock.calx`, `src/directory/service.calx`, `routes.calx`, `limits.calx`. Java `PluginSqliteBackupEngine.java`, `PluginSqliteQueryEngine.java`, `PluginHost.java`, `LocalProviderCallLane.java`. Complete native actual local guest SQL/continuation, backup while writer/rollback, Windows held-clock behavior and full authenticated service directory HTTP. **#1792 is small in upstream file count, not closeable without the guest/local SQL scope/Windows gap**. Existing bounded typed read-only owner and real CPU/wall proof are partial, not complete ABI. Need appropriate Windows/native backend environment rather than infer results from Linux.

- #1735 — full native plugin database backup path through updater/loader and Windows, current exact read-only trusted backup not complete.
- #1792 — actual all local SQL/guest async operations and timing across platforms, current fixed owned read-only LRU proof incomplete.
- #1794 — native HTTP headers/auth/quota/blob routes/trust/central directory; current local archive inspection limits not live equivalent.
- #1801 — Windows platform-specific held-back CPU/wall deadline accounting for native guest (audited gap).

### 6. GPU generation backend (1)
- #1644 — native `src/gpu/{plan,proof,service,system,opencl,helper}.calx`; Java `config/GpuWorldgenSettings.java` and existing `world/NativeWorldgenPlan.java` exact CPU plan/sampler/fill receipts. Actual device/driver/OpenCL compile and execution are absent, as is arbitrary compatible generator graph support. No GPU is available in the current assistant machine; CPU proofs must not be renamed GPU parity. Independent dedicated hardware/backend project and cold output equivalence required.

**Total 8 + 10 + 4 + 5 + 4 + 1 = 32.** Exact current exclusions and partial statuses retained. The current bounded implementations do not close these whole revisions. The next phase requires coherent architecture work across the listed dependencies, with the existing authorization and durability invariants preserved. Isolated component tests and benchmarks must not be counted as complete revisions.
