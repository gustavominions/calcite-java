# Native lazy generic ABI refusal words (CAL-2904 / #1759)

Native `4f7568e30ac8eba02ee6574a13f97d6ffed5689b`:
`src/plugin/host.calx::CoreState.failed`, `last_error`,
`HostV1.call_failed` and `src/plugin/wasm.calx::run_import`. Generic negative
results keep the function/status pair and only format its words for a read;
explicit host details remain a byte snapshot. Successful imports and stale
foreign context returns do not erase the current invocation's error, and
new invocations start empty. The existing Java shared import dispatcher
previously formatted/allocated the generic text eagerly on every refusal.
It now stores the pair directly and materializes words on `last_error` or
an existing owner diagnostic read. Explicit detail precedence, gate ordering,
status values, kept byte snapshots, invocation retirement, feature/capability
policies and execution limits are unchanged.

`CalciteV1ErrorWordsTest` exercises generic and supplied detail replacement,
retained prior bytes, stale context, success, failed last_error, reset and the
actual existing trusted module owner log. Actual optional Chicory 1.7.5
interpreter proof: `lazy-error-words.wat` is a fixed locally authored trusted
fixture using only existing imports, compiled with the pinned Wasmtime
36.0.0 authoring tool into 462 bytes, SHA-256
`7faa93b4b5856004cc598e051e816992995d4b4215250ba5d492c55fa109fa2f`.
`ChicoryLazyErrorWordsFixture` opens these bytes through the existing trusted
`CalciteV1PluginRuntime`, with unchanged feature bits and no requested/granted
player mutation capability. Both eager baseline and lazy candidate return
exactly eight scoped answers: wrong scope, empty fresh invocation, missing
capability retained over successful import, log-budget refusal retained over
success, unchanged words after a stale token, prior kept bytes after a new
refusal, failed `last_error` as the new error, fresh empty reset. None of the
refused operations executes or receives additional authority. The full
ChicoryEndpointTest actual guest suite, direct core, endpoint session,
trusted owner error words and pinned text regressions pass. The existing root
`ChicoryErrorWordsFixture` also passes the actual ordinary negative status,
exact owner log and real unreachable trap/retirement regression.

## Separate same-workload A/B

JDK 21, Linux, CPU 8, one active processor, 250 MiB heap, five independent
JVMs per variant/mode in A B B A A B B A A B order. Each uses the actual
`CalciteV1Core.dispatch` ordinary missing-capability gate, reusable argument
and memory arrays, 200,000 warmup and 500,000 measured refusals. Measured
thread allocations exclude interpreter/boot and whole-server work.

| workload | eager median ms | lazy median ms | eager allocation bytes | lazy allocation bytes |
|---|---:|---:|---:|---:|
| no `last_error` read in measured loop | 28.233 | 4.788 | 56,000,160 | 160 |
| `last_error` read after every refused call | 42.910 | 41.656 | 56,000,000 | 56,000,000 |

Status/output checksums remain -3,500,000 and 133,000,000 respectively.
The occasional-reader microbenchmark is 5.90x faster with effectively no
per-refusal formatting allocation. Every-read does the same materialization
work, with no demonstrated meaningful speed change. This is a narrow
actual dispatcher microbenchmark, not a Wasm throughput, tick or server TPS
claim. Native status words for unlinked newer functions, plugin-specific
folder path diagnostics, native fuel/CPU/wall/crash-report wording and
shared outer service/tick accounting remain separate missing semantics.
