# Native logical mixed lists in stock command storage

Continuation of #1788, actual stock NbtPath and command-storage owners.
Source nbt/tag.calx (Tag.List, addAndUnwrap, identifyRawElementType,
wrapIfNeeded, java_equals), nbt/path.calx and world/command_storage.calx
at synchronized Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.

The Java binary LIST remains homogeneous on the wire/disk. The actual
StockStoragePath evaluator now reads its logical elements: unwrap a
sole-empty-key compound once, never expose the binary wrapper as an
extra logical object, and preserve a literal sole-empty-key compound
with its additional wrapper. Mixed values are encoded as physical
compound lists; after an edit leaves one element type, save that
uniform type again. Nested lists, arrays and compound selectors
retain their own logical types. Logical equality is recursive and
does not treat alternate binary list spelling as a mutation.

Data get/modify/from/merge and function arguments use this existing
owner path; permission checks, bounded parser/matcher, numeric array
coercion, read-only namespace handling and transactional durable
publication remain unchanged. Java still stages the whole edit on
failure rather than adopting native unsaved partial mutation.

## Java 21 checks

- StockStorageMixedListTest: mixed reads/negative index, insertion
  and append/prepend, filter/merge, removal, homogeneous collapse,
  exact double-wrapper preservation and logical no-op controls.
  2,000 seeded mixed-list operations compared to an independent
  logical sequence and SNBT round trip.
- StockCommandStorageMixedOwnerTest: real saved storage source copy,
  compound filter, nested list set, remove/type collapse, read-only
  query and no-op, seven exact journal batches; cold replay after
  deleting the namespace file.
- StockCommandStorageNativeOwnerTest and StockCommandStorageFilterOwnerTest
  retain all previous 34/33 fixture command outcomes. Each former
  heterogeneous refusal now asserts a real mixed append, physical
  wrapper bytes, no-op and cold replay (30/25 total durable batches).
- Prior StockStoragePathTest (34 native edits/5 reads),
  StockStorageFilterTest (33 edits, 32 native states plus staged
  rollback, 11 reads), StockCommandStorageOwnerTest (real readonly
  refusal and macro compound) passed.

This ports the previously unsupported logical mixed-list behavior,
not native in-place failure side effects, namespace lending, broader
data sources, or a throughput measurement.
