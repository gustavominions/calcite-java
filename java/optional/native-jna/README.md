# Native plugin adapter

This optional Maven module supplies the `native` backend through ServiceLoader. Install the
Java server artifact in the local Maven repository before packaging this module. Put the module
and its JNA dependency on the server classpath to enable it.

The operator must explicitly trust the native library before selecting it. Loading a library
executes its constructors and gives it full process access. The adapter supports the C
`calcite_v1` ABI on 64-bit little-endian hosts. It cannot meter or interrupt native code,
enforce native heap budgets, or safely unload a library. Mappings and callbacks remain pinned
until process exit. A mapped path cannot be opened again in the same process. Calx native
libraries requiring Calx runtime initialization are refused.

The checked-in callback signatures are generated from `plugins/sdk/include/calcite_v1.h`.
Run `python java/optional/native-jna/generate_abi.py` from the repository root after ABI changes.
The adapter limits each callback's transferred data to 16 MiB. Calls from other threads or
outside the active invocation are rejected.
