# Optional calcite_v1 Wasm runtime

The optional module also provides the online cohort runtime through `ServiceLoader`.
Put the module and its Chicory dependencies on the server classpath, then use
`--play ... --wasm-plugin ID=FILE` for each explicitly approved module. The
online entry grants events, commands and persistence with the core feature.
The backend factory and compatibility provider share the stock chunk event host.
A metered Wasm fixture reads the event chunk on first FULL and on unload; the previous callback's handle is stale, and reading does not grant permission to save plugin data.

The provider rejects oversized modules and unsupported command parsers. The
command tree is projected for each player at join. World mutation and regional
task ownership remain incomplete.

## Endpoint fixtures

This optional Java 21 module runs a small **straight-line** subset of calcite_v1 WebAssembly through the Chicory 1.7.5 interpreter. It is deliberately absent from the normal server build, has no plugin-directory scanner, and must not be used to accept untrusted production plugins. It neither loads native code nor replaces the upstream Wasmtime runtime.

## Build and repeat the fixture

From the Java port root on a machine with Maven and JDK 21:

```sh
mvn install
mvn -f optional/chicory/pom.xml verify
```

The second lifecycle compiles with `-Xlint:all -Werror` and runs an executable test in a separate JVM. It executes the **actual binary**, provided in transport-friendly hex (`fixtures/echo.hex`), not an emulation of its expected calls. The independently authored WAT sources are `fixtures/echo.wat`, `fixtures/scratch-target.wat` and `fixtures/abi-negotiation.wat`. To recreate the fixture binaries (optional; the normal test does not need Python):

```sh
python -m venv .venv
.venv/bin/pip install wasmtime==36.0.0
.venv/bin/python fixtures/regenerate.py
git diff --exit-code -- fixtures/echo.hex fixtures/scratch-target.hex fixtures/abi-negotiation.hex
```

The compiler in this recipe only translates WAT to bytes. It is not used to run the Java test or measure the original server. The binaries are 508, 388 and 223 bytes; their digests are pinned in the tests.

## What is exercised

The echo guest imports nine names: `abi_version`, `has_feature`, `has_capability`, `last_error`, `log`, `plugin_id`, `invocation_input`, `invocation_output`, and `take_result`. It exposes the required ABI/load/call functions, the optional unload callback, and its fixed memory. Load returns the LE version bytes `01 00 01 00`; call returns the input bytes through guest memory and logs the text; unload recovers the plugin ID using an undersized buffer and `take_result`. Tests cover normal/empty/full-page buffers, out-of-range pointers, stale caller tokens, repeated calls, unload, wrong-thread access and preflight refusals. A callback result is not a committed game-world change.

The scratch guest adds two imports, `scratch_read` and `scratch_free`, and checks the upstream load convention: a nonnegative status publishes load output as the plugin's reserved read-only target map at handle `0x0800000100000000`. Subsequent callbacks see that same snapshot, with unsigned offset/length clipping and retry through `take_result` when the buffer is too small. Ordinary callback output does not replace it. The fixture exercises a positive load result, a refused load, and voluntary unload normalization of status `-4`. The Java core test additionally checks range/handle error ordering. Invocation-local chunk-NBT scratch buffers are exercised in the standalone core test. This optional guest profile does not wire directory or region services and does not create such buffers. See the [original-host fixture instructions](fixtures/reference/README.md).

The ABI negotiation guest uses only two existing imports and omits unload.
It runs as precompiled Wasm in the original host and through the existing Java
fixture interpreter. Same-major guests keep seeing the host's actual ABI bytes,
even if their minor differs; a different major is refused. See the
[pinned comparison](fixtures/reference/WASM-ABI-NEGOTIATION.md).
The explicit eleven-ID allowlist now uses the verified import signatures
rather than duplicating them. This does not enable any additional imports or
change the preflight grammar.

The separate [owned task Wasm rehearsal](fixtures/reference/OWNED-TASK-WASM.md)
requires an explicit test invocation and accepts no guest file or module bytes.
Its fixed guest schedules a task inside a synthetic regional loan and verifies
the callback after a detached owner transfer. It also cancels validated
tasks before dispatch, with separate proposal, acceptance and barrier
checks. The eleven-import endpoint still rejects that guest in preflight.

The default endpoint creates a global-scope token per invocation and grants no capabilities. It verifies the Java owner thread, live invocation, caller instance, and exact token at host-call entry. `has_feature` deliberately returns false even for “core”: the profile does not implement the complete feature. Flat integer calls delegate to `CalciteV1Core`. Guest pointers use unsigned 32-bit semantics. Only requested ranges are copied; the staging page is reused.

## Explicit service binding

The extended `ChicoryEndpoint` constructor accepts grants, feature gate bits, an event-registration binding and `CalciteV1EndpointSession.Services`. This binds actual Wasm load, call and unload exports to the host's staged services. Use `load(tick)`, `call(kind, target, input, tick)` and `unload(tick)` for the host tick. The caller owns the services and their lifetime. A successful callback publishes its staged changes; a negative return discards them. Guest traps close the endpoint.

The additional allowlist contains event subscription (74), permission registration/check/namespace (83, 84, 171), data read/write/remove (85–87), and task schedule/cancel (90–91). Data requires the persistence grant. Event subscription requires the corresponding feature gate. The global task service supports global owners. The data service supports global, player and world owners when the host can resolve their handles. The endpoint does not dispatch events or due tasks automatically. The host must route the resulting registrations and task descriptions to `call`.

This mode keeps the same straight-line instruction grammar and fixed memory page. It permits up to nine integer parameters and the explicitly listed imports. It remains an experimental endpoint with no general Wasm control flow, full feature advertisement, or production server loader.

## Optional host lifecycle

`ChicoryPluginHost` owns a load-ordered set of these bound endpoints. Supply trusted `Module` values to `loadTrusted`, then call `start`, `tick` and `stop` on the same owner thread. The host sends the server lifecycle and tick events, orders committed built-in subscriptions by priority and load order, and routes due global tasks to the originating guest. `Delivery` values expose callback status, output, logs and faults. `dispatchGlobal` also accepts a trusted NBT frame for a read-only, noncancellable global event.

Use services dedicated to this host and its plugin IDs. The task queue is shared by the host's endpoints, and the host consumes its due entries. The caller owns and closes the data service after stopping the host. The host has no automatic server hookup, directory discovery, dependency resolver, regional event binding, editable event support or hot reload.

## Limits and deliberate differences

| Resource | Admitted profile |
| --- | --- |
| Module / input | At most 8 KiB of module bytes; at most 64 KiB input per call |
| Memory | One defined, exported, unshared page; min = max = 1 (64 KiB) |
| Structure | ≤16 integer types, ≤6 integer parameters/function, exactly one i32 result, ≤11 imports, 3–4 defined functions and ≤5 exports |
| Execution | ≤128 instructions per defined function, including end. Only integer constants, parameter reads, drop, end and direct imported calls. No guest-to-guest calls, loops, branches, growth, globals, tables, data, starts, custom sections or WASI |
| Host access | Known calcite_v1 imports with exact types; no native, filesystem, network, process, clock or game-world access |
| Refusal | Unsupported imports rejected at admission, **not** linked to upstream-style forward-compatibility stubs. Calls before load, after unload or from another thread fail. Runtime exceptions poison the endpoint |

A small preflight reads bounded vector lengths **before** the general parser sees the bytes, checks each section/body length and caps immediates, indices, functions and instructions. Chicory then performs its Wasm validation; allocation is fixed for guest memory. These local bounds are not a wall-clock guarantee, an OS sandbox, or a quota on the number of endpoints created by a caller. Typical compiled Calx/Rust modules use constructs this module intentionally rejects. Full control flow requires separate metering, isolation decisions, cumulative resource tests, broader ABI support and replay against upstream before enabling real workloads.

## Performance

The optional `--bench` argument to `calcite.plugin.wasm.ChicoryEndpointTest` times this **one** warm, in-process 13-byte echo (three host callbacks including UTF-8 log decoding, output cloning and checksum consumption). Before adding the scratch calls, a development run with Temurin 21.0.13, fixed 128-MiB heap, AMD EPYC 9V45, 10k initial iterations and five 100k batches observed 1203.5, 686.9, 774.7, 833.9 and 708.8 ns/call (median 774.7). This is descriptive, single-process timing, not a JMH result, GC claim, native speedup or server-throughput comparison. A valid parity claim needs matched callbacks using the pinned original Calcite host, equivalent inputs, warmup, multiple JVMs/processes and allocation/CPU profiles.

## Sources and provenance

* [Pinned upstream ABI signatures and required exports](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/src/plugin/wasm_v1.calx), [runtime/linker behavior](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/src/plugin/wasm.calx), [MIT license](https://github.com/ellipog/calcite/blob/2246d8100a78d9ab7784a3907e5d95fb0e051c80/LICENSE). Retain the parent repository's MIT license, copyright and notices.
* Chicory [host function](https://chicory.dev/docs/usage/host-functions/), [execution modes](https://chicory.dev/docs/usage/execution_modes/) and [memory](https://chicory.dev/docs/advanced/memory/) documentation. Maven resolves Chicory as a dependency under its own license; no third-party JAR, native library or compiler is vendored here.
