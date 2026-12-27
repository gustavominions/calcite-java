# CAL-2904 / #1759 — words for a rejected host ABI call and operator callback failures

Native 4f7568e30ac8eba02ee6574a13f97d6ffed5689b, upstream 0a957126. Source: plugin/abi_v1.calx status_name and HostV1.call_failed, plugin/wasm.calx run_import, plugin/host.calx invocation last_error and call_failed; test/plugin_error_words.calx. A valid invocation remembers the last negative ABI status as exact function name and status word unless that failing host operation supplied its own detail. A stale context says nothing of the current invocation. Successful operations do not erase the last failure; new invocation starts empty. Unknown function is named unknown. CAL-2751 and CAL-2801 also distinguish Wasmtime fuel exhaustion and actual wall/CPU budget termination.

Java CalciteV1Core is the existing shared import dispatcher reached by the optional Chicory import adapters and native backend as well as the active CalciteV1CohortHost's ModuleSession. The bytes of its last_error slot previously changed only via manually invoked lastError, not when any real dispatch failed. The existing ModuleSession reported only numeric negative callback status, and checked backend errors were wrapped with no visible reason in the caught exception text.

Patch wraps the existing dispatch path after the ORIGINAL owner/context gate: same dispatch statuses, arities, authorization order, feature/capability policies, staged effects and kept-result behaviors. On negative non-stale return, preserve any explicit host error supplied during that operation, else record name + colon + status from existing synced catalog. Owner-only getter exposes words for the production ModuleSession's load/callback/unload diagnostics. Preserve original phase-specific behavior, RPC negative-result and unsupported-unload exceptions to fault accounting; append exact refusal words or status name and sanitize the single-line message. Checked backend exception wrapper retains its actual detail and cause. No plugin permissions, grants, invocation lifetimes, admission/version behavior, fault limit or budget policy changed.

Actual new test runs both the real dispatcher and active CalciteV1CohortHost's trusted module-factory boundary (Java scripted backend, not a Wasm interpreter). The previous implementation fails after permission refusal (empty last_error rather than expected word). Candidate matches player_set_game_mode: missing_capability, log: budget_exceeded, unknown: unsupported, last_error: bad_argument; successful calls and stale foreign token preserve refusal, short-buffer saved words stay intact after later failure, next invocation empty. Real loaded module's callback log reports actual log budget refusal, negative load logs the same reason, checked backend stop surfaces its actual reason in Delivery. No changed capability status or success publication. 15 existing suites pass, including core, endpoint session, provider loss, loader policy, import contracts, manifest/order, Java plugin loader, permission vote, scheduling and session data, Wasm import/export metadata, task barrier/rehearsal. Baseline/candidate/new logs available. JDK21, CPU3.

Scope of the original Java scripted witness: active shared ABI words and module-owner diagnostics. It did not exercise an interpreter. The original native time/fuel/runtime portions remain pending.

## Actual pinned Chicory interpreter receipt

Chicory `runtime` and `wasm` 1.7.5 were recovered from their official Maven
artifacts and checked against the published hashes. The complete optional
profile compiled with `-Xlint:all -Werror`. The new trusted local
`error-words.wat` fixture (Wasmtime Python 36.0.0 WAT-to-Wasm authoring
only, 520 encoded bytes, SHA256
`6a6627e9736463cb73c7cff9d0d879a988f56fcacd2ffa0c9a163e5fb1b2cdca`)
uses the existing actual `ChicoryEndpoint.module` and `CalciteV1CohortHost`.
It returns the real copied `log: bad_argument` bytes after a bad log
level, a successful log, and an unrelated stale token; the next invocation
starts empty, a negative callback emits exactly `plugin words callback
returned -1: log: bad_argument` and discards its output. A third callback
proves its previous checks completed with `trap-ready` then executes the
deliberate Wasm `unreachable`; the actual interpreter trap reason is
`com.dylibso.chicory.runtime.TrapException: Trapped on unreachable instruction`,
status -19 with no output and no later callback. The prior chunk-event
fixture assertion expected only the historical numeric return; all four
real denied callbacks now assert the exact
`plugin chunks callback returned -7: data_write: missing_capability`
words, while still requiring no persisted writes.

The full `ChicoryEndpointTest` including this actual fixture passed, as
did the three existing encrypted `ChicoryCommandPreprocessTcpFixture`,
`ChicorySlashCommandsTcpFixture`, and `ChicoryPluginSuggestionsTcpFixture`
with the actual guest interpreter and pinned stock assets. The full suite
includes actual rollback, repeated-fault disable, player/resident effects,
chunk/NBT, inventory, clock and scoped owner checks. No production import,
permission, grant, fuel, memory, or admission policy changed. This validates
actual Chicory error words and one deterministic trap/retirement only,
not native Wasmtime wall/CPU-clock or fuel scheduling, crash reports,
custom data_folder diagnostics, instance recreation or later-ABI imports.
Java's preexisting fixed instruction budget remains untouched; #1759
remains partial.
