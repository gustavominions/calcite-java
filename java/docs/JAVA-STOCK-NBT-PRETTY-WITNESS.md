# Native stock data query presentation and source-first loading

Sources: synchronized Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
nbt/pretty.calx, server/network.calx data_printed/data_got/data_command,
math/mth.calx floor.

StockNbtPretty ports the native rich TextComponentTagVisitor to the
existing admitted data get output: aqua keys (quoted keys keep plain
quote siblings), green strings, gold numeric bodies and red suffixes,
ordered separator/empty siblings, mixed logical lists, native
depth marker and primitive-array 128-element marker. Ordinary
compound output uses Java hash traversal, not the previous globally
sorted plain SNBT. Historical internal native map capacity after
arbitrary remove/re-add churn is not reconstructed. Error
diagnostics still use plain SNBT as native does. Expanded component
tags, modified UTF and bytes are checked against the current Java
wire budget; no expansion of the storage or packet limits.

Existing scaled read-only storage/entity feedback uses vanilla's
Locale.ROOT two decimal places and saturating floor. A real numeric
NaN is not an invalid tag type. No selector, admission or permission
changes. Modify resolves all existing source values before loading
the target namespace, mirroring native manipulateData. A failed
source therefore neither opens nor publishes the target.

Java 21 evidence:
- StockNbtPrettyTest reproduces all nine source nbt_path.calx
  printing fixtures and exact eight-piece single-entry shape;
  hash ordering, depth/array markers and expanded budget refusal.
- StockCommandStoragePrettyOwnerTest verifies the actual exclusive
  saved owner rich mixed query, five scaled values (including -0.00,
  NaN and positive/negative saturation), rejected scalar type and
  two source failures that do not load the target; physical bytes
  unchanged, no rescue batch.
- Prior native filter reads now assert the rich component for the
  same independently expected logical tag. Nine other focused path,
  mixed, string and durable storage/grammar tests pass, including
  all prior 34/33 edits and existing cold-byte witnesses.

Source-derived fixture validation, not a new Calx executable run or
full revision/TPS claim.
