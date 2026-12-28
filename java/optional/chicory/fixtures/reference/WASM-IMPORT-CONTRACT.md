# All pinned calcite_v1 Wasm import signatures

Upstream: `2246d8100a78d9ab7784a3907e5d95fb0e051c80`. Copy
`wasm_import_contract_reference.calx` into that checkout's `src/`:

```sh
calx build --release src/wasm_import_contract_reference.calx -o /tmp/wasm-import-contract
/tmp/wasm-import-contract > /tmp/wasm-import-contract.calx.txt
# From this Java checkout, after ./build.sh test:
java -ea -cp target/jdk-build/classes:target/jdk-build/test-classes \
  calcite.plugin.CalciteV1WasmImportContractTest > /tmp/wasm-import-contract.java.txt
diff -u /tmp/wasm-import-contract.calx.txt /tmp/wasm-import-contract.java.txt
```

Repeat the same commands at `faf2c24c2dcfba01d0c4c6195a942c7e0902e8f1`
with `--synced` after the Java test class name to compare all 205 declarations
in the synced ABI 1.1 snapshot. The default Java output keeps the original
199-row reference. At the pinned source target `1644c95eee1d00e37f5a1442c961dde3dc5e6620`,
use `--published` for all 276 declarations through ABI 1.17. All modes
check the version boundary; none of them enables an import. At native
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, use `--latest` for all 427 declarations
through ABI 1.26. This also publishes the native 82 event and 16 provider descriptors,
including function 425 and event 61 for virtual menus, without making them linkable.

The reference runs the original generated `plugin.wasm_v1.wasm_import`
and `valkinds` for every known ABI ID in the chosen snapshot, and checks that
out-of-range IDs are absent. Java takes those exact lowered signatures and their
declared minors from the pinned upstream Wasm table and TOML. From this checkout,
`python3 java/tools/gen-wasm-import-catalog.py /path/to/upstream --check` checks the pinned
source. `--source-tree` can instead validate an exact extracted native tree by the three
SHA-256 hashes; no unpinned tree can supply declarations.
The general Chicory loader binds only distinct imports requested by the module
and declared for the host ABI (still 1.1). A same-major guest using older calls
can load, but any newer import cannot link. The shared live plugin loader also rejects
an operator-provided manifest below the actual linked import minor before guest `on_load`;
the independent SDK marker remains major-only, as in Calx. Grants, features and owner scopes
are still enforced when the plugin calls the host.
The comparison covers exact numeric parameter and result types, context
and handle carriers, pointer/length pairs, scalar output pointers, and
the distinct output buffer pointer/capacity pairs. All direct Wasm
results are i32 even for functions with a typed output in memory.

On both sides, synthetic scalar slot values project the widening rule
from `wasm.calx`: retain 64 bits for i64/f64, and zero-extend i32/f32
from their low 32 bits. The fixture does not call the Wasmtime adapter.
The upstream unknown-import status is included as a reference constant;
Java only reports that a name or ID is unknown to the table. This
catalog alone does not recognize runtime hooks, link anything, install
stubs, dispatch calls, read memory, check authorizations or imply any
coverage of a particular host function. No file or guest module is
opened or executed by this comparison.
