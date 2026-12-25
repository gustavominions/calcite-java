# Source-port audit: 6dcf75e8 to 0a957126

Scope: original Calcite commits
`6dcf75e82372b44e2650dee6a5202024a3050121..0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
Java-port basis `05356a51`. There are exactly **112** commits, no reverse
commits in the original ancestry. The read-only commit inventory
`upstream-112-commit-qa-inventory.json` includes every commit and its
native source/test paths. Across the range, 238 distinct native non-test
source paths and 242 native test/support paths were touched (union of
per-commit path sets; not a count of missing Java files).

The unchanged 85,976 sealed fixture inventory is not the full port. New
native integration tests, production reachability, and source contracts
must be assessed separately. The current original native oracle was built
from exact main and its prescribed compiler; the strict corpus trees match
the preceding verified profile. That supports a new reference profile but
does not prove Java-port functionality on this revision.

## Plugin logical ABI, not runtime support

The prior native schema was read from exact public source; its Git blob
hash was verified as `376920b23233d458fa7ed93d02707430d1eebfdc`. Current
native metadata is ABI **1.26**; base was **1.21**. Java-port's *actual*
`CalciteV1Catalog` advertises 1.1 and contains function IDs 0–198, 58 events
and 15 providers. All present Java IDs/names match current native names.
Do not equate catalog presence with implemented dispatch.

| Logical rows | Previous native | Current native | Added in 112 commits | Java catalog | Absent from Java catalog |
|---|---:|---:|---:|---:|---:|
| Functions | 301 | 427 | 126 | 199 | 228 |
| Events | 80 | 82 | 2 | 58 | 24 |
| Providers | 15 | 16 | 1 | 15 | 1 |

Of the 228 unlisted current functions, 102 were already in the prior native
schema and 126 are new. This is a logical-row deficit only. New 1.22 adds 121
functions (116 `live`, four worldgen, one net); 1.23 adds world state and
game rule, 1.24 adds relative player move, 1.25 adds virtual menu
interactivity, 1.26 adds chunk resend. 1.23 adds two events, and 1.22 adds
the feature provider. New capabilities/features/layouts also require their
own contract and ownership tests. The existing native command_reply row
also accepts live scope in the current native schema; no change to Java
permission or scope behavior is authorized by that observation.

The companion `abi-delta-0a957126.json` enumerates all 427 functions, 82 events
and 16 providers by ID, minor and domain; each row separately says whether
it was added in the new range and whether Java catalog metadata exists.
It **does not** mark a Java function implemented just because its metadata
exists, or recommend advertising an unsupported ABI version. Keep old ABI
guests working; implement owner-scoped calls and verification before
raising version/features. Preserve current trust and authorization gates.

## Exact narrow migration receipts

- #1830 CAL-3228, slotless legacy child container item: Java already
  defaults a missing/non-numeric Slot to zero via HistoricalComponentItems.
  The newly ported SlotlessContainerMigrationTest mirrors the native
  datafix_damaged fixture. It passed original order and all three entries
  (0 stone x3, 4 dirt x1, 0 sand x2), with source DataVersion unchanged.
  No redundant production fix was added for already-equivalent behavior.
- #1746 CAL-2676, detached datafix.given dispatch: GivenDataMigration
  connects existing structural, block-state, text and item stages without
  binding the plugin ABI, with distinct unknown-kind and invalid-value
  errors and future-version passthrough. GivenDataMigrationTest covers
  the official datafix_given fixture (including mod block/property
  preservation, pre-flattening wool, text component shape and command
  text as data, nested structure inventory and opaque mod fields), plus
  item stack conversion and current/future and refusal checks. The current
  original native test was built offline using ff3db0faa, release, and
  printed `ok`; the separate item-value native witness also printed
  `ok item`. Both Java tests passed with JDK21 against the exact Java-port
  source basis. This is a detached source slice, not bound live_data_fix
  #418. Native diagnostic warning collection and unsupported historical
  typed stages are still outstanding. No plugin host version, feature,
  capability, load or permission change is made.

## Plugin, command, datafix and lifecycle source-review matrix

The native test names below are from the actual commits' changed paths.
Java symbols/tests are existing relevant coverage, not a claim that new
native behavior is fully covered. Only the two detached tests above were
run for this audit. Keep performance restructuring after functional port.

| Upstream work | Existing Java basis | Required follow-through |
|---|---|---|
| #1743 restart waits for reloaded players; #1752 hot restart custom blocks and pack; #1783 net intercept restart test | OnlinePluginLifecycleTest, CalciteV1LoaderPreviewTest, CalciteV1JoinQuitDispatchTest | Native plugin_live_services, support/restart_waits, restart_translated, handoff. Need old/new instance lifecycle and same player/session/pack/custom registry retention on real owner; do not infer from detached preview. |
| #1747 package resource packs up to 250 MiB | CalciteV1ResourcePreview metadata-only, LegacyBundle entry cap is a distinct format, CalciteV1ResourcePackStatus | Native plugin_packs and resource_assets owner contract. No blanket limit change: per-pack validation, bounded file streaming/storage and publication completion; test exact boundary and malformed data separately. |
| #1735 plugin database backups; #1792 short SQL; #1801 held-back time Windows; #1819 Wasm clock | CalciteV1WasmImportContract/Imports, CalciteV1Core, plugin data/service classes | Native plugin_io, plugin_held_back, plugin_wasm. Owner-aware actual elapsed CPU/time budgets, fail closed, durable consistent database snapshot; no blanket deadline relaxation. |
| #1759 Wasm call failure words | CalciteV1WasmExportPreviewTest, CalciteV1WasmImportContractTest, CalciteV1LoaderPreviewTest | Native plugin_error_words, plugin_hold_tick, plugin_mob_ai_layers. Map full loader/status reason propagation; distinguish plugin stopped/error without exposing internals or changing gate. |
| #1746 live plugin/mod integration | CalciteV1Catalog/Core, trusted Java callback classes, CalciteV1CohortRuntime, PluginCohortCallbacks | 121 new function rows, feature provider and custom live registry/scope contract; native plugin_live_* suite includes owners, handovers, state, entities, blocks, inventory, damage, fluids, maps, feature generation. First implement detached value/layout and ownership tests, then owner services and native/Wasm guest routes. No feature version advertisement before actual capability. |
| #1782 retain cooldown when base handles item use | CalciteV1ItemUseTest, LiveStockItemUseWorld, ItemCooldowns | Native plugin_item_use. Existing ordinary cooldown clock does not establish plugin-provided cooldown; test exact noncancelled flow, owner state, packet and expiry. |
| #1689 world state and rule events | StockRealmPluginClockTest, CalciteV1TickClockTest, CalciteV1WorldViewTest | New IDs 422/423, event IDs80/81, native plugin_world_state/plugin_live_state. Implement world-specific snapshots plus actual event dispatch with stable scoped handles and ordered state-change notifications. |
| #1802 relative move | CalciteV1TeleportTest, CalciteV1MovementDispatchTest | New ID424, native play/plugin_boot/plugin_loader. Existing teleport callbacks aren't equivalent to non-stopping relative movement; owner packet and simulation readback required. |
| #1798 queue many small plugin messages | CalciteV1PlayerMailTest, CalciteV1TaskBarrierWarningTest, CalciteV1PendingPlayerTasksTest | Native services/loader/isolation changed; keep bounded queue and deterministic deferral; reject oversized message and preserve earlier valid order, no budget bypass. |
| #1781 virtual interactive menu | CalciteV1InventoryClickTest, CalciteV1InventoryWriteTest, CalciteV1PlayerInventoryTest | New ID425, native plugin_vanilla_items. Native custom slot behavior includes per-slot input validation, simulated click result and existing inventory transactions; ordinary inventory tests don't establish plugin virtual menu support. |
| #1796 connection resend chunk | CalciteV1RegionChunkTest, CalciteV1ChunkRecordsTest, StockPluginChunkRecordsTest | New ID426; native chunks/resend/plugin_net_hooks/plugin_protocol_translate. Need retained loaded chunk, correct viewer owner, encoded packet and rejection on absent/unauthorized context; no live networking or authentication changed here. |
| #1749 /locate replay | ReplayInputTape, existing source replay infrastructure | Native cal_3075: replay with unsaved lookup generation, deterministic input and owner state; use read-only local fixtures, not just command parse. |
| #1780 coordinate suggestions, #1808 full argument completions | CommandParser/CommandReader, StockSuggestionMatches, StockCommandTree, StockRecipeSuggestionsTest, StockPluginSuggestionsTcpTest | Native commands/cal_2686. Actual OnlineServer suggestions currently routes recipe, stopwatch and scoreboard trigger (plus other plugin paths). Need a shared grammar-aware completion dispatcher, exact UTF-16 replacement ranges, coordinates with relative/local syntax, selector/team/registry entries, redirects, sorted matches and unchanged operator eligibility. |
| #1789 selector in-place and #1788 storage edit path | StockPlayerSelectors, SavedWorldStart.StockCommandStorage, StockCommandStorageOwnerTest | Native selectors_in_place, storage_commands: preserve arrival/accessibility order and ties; preserve mutation/failure/dirty-save semantics and mid-function loot reads. Native speed strategy is post-port, full behavioral witnesses not. |
| #1790 suggestion tie optimization | StockSuggestionMatches, StockPluginSuggestionsTcpTest | Native suggestion_ties. First match ordering and replacement ranges, then measure any implementation optimization. |
| #1830 damaged old container | HistoricalComponentItems, new SlotlessContainerMigrationTest | Done for exact native regression. Does not imply all damaged-data boundaries are equivalent. |
| #1832 contract documentation and #1854 loader test timing | existing callback docs/tests | Preserve stated behavior on death/player quit, do not add guarantees. Run loader tests with bounded waits; no permission or deadline weakening. |

Provider-journal and plugin world lifecycle/storage commits (#1755, #1686,
#1769, #1625, #1786, #1805, #1844), saved terrain and retrogen, generator
scheduling, runtime admission and deep sleep require coordination with
their storage/generation/runtime owners. Plugin directory service limits
and bundles (#1794, #1822, #1833) have separate file/metadata/host
contracts; do not treat a local bundle parser as a directory service.
The exact commit inventory includes these and other owner buckets.
Authorization/trust contract changes (#1841), brand/mod owner admission
(#1797), and existing auth are review-only in this slice; no weakening.

## Ordered QA gates for the new port

1. Freeze exact 112-commit manifest, base/current source/compiler receipt,
   and unique owner assignments. Port semantics first on java-port;
   native performance-only structure refactors require equivalence
   evidence, not an arbitrary Java rewrite now.
2. Add native-derived deterministic tests for new contracts, including
   detached value/datafix layouts, exact byte and failure status outputs,
   bounded plugin calls with existing authorization, and owner integration.
   Keep metadata, tests, actual implementation and unsupported rows separate.
3. Build exact Java-port integration revision, then run affected Java
   tests and offline native witnesses. Re-run the fixed current oracle
   inventory against actual native original and Vanilla axes; Linux and
   Windows remain independent and require platform-native receipts.
4. Exercise local saved-world/multiplayer owner paths, lifecycle, storage
   recovery, plugin service/fixture routes (where the actual ABI exists).
   A detached test or syntax parser is not a live implementation. Keep
   the official two-client user test separate.
5. Only then merge functional source baseline into perf-hot-paths and
   repeat the direct current Calx terrain/decoration/server-owner benchmarks
   under matching inputs, assets, host and exact outputs. Never change a
   parity percentage because more source was typed or a benchmark got faster.

Remaining coverage cannot be represented by the 112 commit count or
ABI row count as a whole-server percentage.
