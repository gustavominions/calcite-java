# Native command storage string sources

Source: synchronized Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
server/network.calx data_sources(DataSource.Text), cut_text, and
nbt/path.calx set_tag(AllElements).

The existing parser already admitted data modify storage ... string
storage <id> [path [start [end]]]. The actual StockDataCommands
owner now evaluates that native ordinary storage source: strings use
their own text, numeric scalars their SNBT, collections/compounds
return the expected_value diagnostic. The complete source list is
converted before any target edit, then the existing staged shared
NbtPath machinery publishes one durable namespace change. Substring
cuts use Java's UTF-16 code units and native negative-index
normalization; invalid_substring includes both adjusted indexes.
No entity/block source, command permission, or file authority change.

Also ports native empty primitive-array AllElements set's count of one
when a nonnumber is declined: the command succeeds but unchanged
physical bytes are not journaled. Java deliberately retains its
existing durable-first rollback for invalid nonempty array sets.

Java 21 actual exclusive owner test:
- 9 string source edits (plain text, all numeric types, multi-source,
  last-value set, cut including supplementary Unicode and isolated
  UTF-16 surrogate), 9 errors (adjusted bounds, late mixed source
  compound, collection/root refusal, missing path, merge expected
  object), 3 empty-array success-with-no-save controls.
- 11 exact physical journal batches, source namespace unchanged,
  no extra batch on query or rejected edits, deleted file restored
  to byte-identical cold image; all saved values asserted.
- Seven prior mixed/filtered/homogeneous and actual storage owner
  suites passed unchanged, including 34/33 native fixture outcomes,
  2,000 mixed list operations, 30/25/7 exact physical batches,
  read-only and stale save refusal.

Native source comparison, not a new executable Calx benchmark.
Full in-place error side effects, computed sources, other accessors,
and broader namespace lending are still separate.
