# ordinary command-storage path behavior

Scoped correctness port associated with original Calcite #1788 at
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler
`ff3db0faa92327a95489169732761d34c24ce9a7`. This is not the native
in-place storage allocation optimization.

The previous live data-modify implementation used only the last
source tag in all cases. Original DataCommands sets to the last
source, but inserts all sources in order and merges all source
compounds in order before applying the combined compound. The
StockStoragePath evaluator now follows those behaviors for the
ordinary child-name, index and all-element paths used by the existing
stock data owner.

* Plain homogeneous lists: append/prepend/insert use every source,
  including from another storage's [] path; negative indices match
  native insert-from-end semantics. Set uses only the last source;
  merge combines each source compound. Missing containers are created
  with their appropriate list or compound type, including the first
  element of an empty [] selection. Reads, sets and removals observe
  element order and counts.
* Byte/int/long arrays: ordinary [] and index reads return typed
  tags; numeric insertion, replacement and removal preserve array
  type. Integer narrowing/wrapping and fractional floor/clamp use
  native NumericTag conventions (not truncation toward zero).
  Non-numeric insert sources are skipped before index checks.
* Staged edits track the actual native edit count in this slice,
  including multiple element sets/removals and expected-list,
  expected-object and invalid-index errors. Command success is based
  on that count rather than only equality of the final NBT. In
  particular an int 257 set into a byte currently valued 1 counts
  as a successful native edit. The unchanged physical Java image is
  still not rewritten, preserving its existing exact no-op behavior.

The current storage owner remains the only publisher: the same
exclusive-world checks, verified saved-file image, journal, rescue
replay, readonly/stale refusals and codec budgets are used. Source
values are obtained before the edit, so self-append gets a snapshot
rather than observing subsequent inserts. Filtered/root-matching
paths are covered in the follow-up below. Heterogeneous lists remain
out of scope; recognizing their spellings does not imply live
logical wrapper decoding. The native in-place partial mutations that
can remain in a held compound after an edit fails or is unsaved,
depth/codec extensions, and the storage-backed live loot/selector
loans, execute store and full #1788 20,000-case behavior have not
been ported here. Failed edits remain staged and never install a
partial physical write. No permissions, filesystem, authentication
or ABI behavior is changed.

## verification

`tools/reference/storage_path_fixture.calx` uses original
CommandStorage.change, NbtPath and StorageEdit; for the source
operations it reads the original path results and applies the same
combination of insert/set/merge shown in DataCommands. The fixture uses
two synthetic stored compounds. To build, copy the fixture to
`src/rig/port_storage_witness.calx` in the exact original checkout,
then `calx build --release src/rig/port_storage_witness.calx -o storage-witness`
with the pinned compiler, run it and remove the copied source.

Native witness TSV SHA-256:
`711d45243d7f38215ba448793a193c1f7d656529e43cceed1af8fbfaa80eee01`.
Native binary SHA-256:
`b549c52c80cf321a8532d81abff09390829ef6951585b6b61b4b1650b3a4c897`.

StockStoragePathTest compares all 34 native edit outcomes (count or
error, and complete logical NBT after each) and 5 path read results.
This is semantic NBT equality, not a claim of matching native
compound-map byte order.

StockCommandStorageNativeOwnerTest executes all 34 actual storage
commands through the exclusive saved-world owner, verifies their
feedback and both stored compounds in memory and on disk, and checks
29 exact namespace journal batches including the two setup saves.
No-change/error cases and the same-byte successful conversion leave
the physical file unmodified; every actual changed file's bytes
match its journal record. The numeric byte get scaled by 2 yields
-256, querying multiple array elements reports the expected error,
and unsupported mixed-list edits and permission 1 make no saved change. After
closing and deleting only the temporary namespace file, cold rescue
replay recovers its exact final bytes and both original compounds.

Existing StockCommandStorageOwnerTest and CommandNbtPathTest passed;
the former separately exercises readonly, stale and malformed saved
data refusals with no replacement of the refused namespace. No
official clients, network requests, full original storage test or
performance benchmark is claimed.


## follow-up: matched path selection and edits

At the same original revision/compiler, the existing storage owner
now supports the homogeneous NBT filters `{...}` (root), `name{...}`
(compound child), and `[{...}]` (list elements). Compound patterns
match recursively by typed key/value subset; a list pattern matches
elements without order dependence, requires the actual list to be at
least as long, and matches an empty list only when it is empty. The
same actual element can satisfy repeated pattern entries. Arrays use
typed ordered equality and are not compound-matched element lists.
Quoted child names are supported. Missing matched child/list elements
are made from the pattern for the same nonterminal/merge cases as
native; terminal set/remove, including a root match, do not invent
new matching compound children or replace the root. A terminal
matched element set on an empty list creates the value. Source
selection, reads and function arguments all use that same evaluator.
No new command roots or privilege behavior.

The path failure reports the native failed prefix when a search
fails or the required edit parents do not exist. Intermediate
creation and all edits are still staged immutably. The stock
4096-code-unit parser/64-level NBT depth constraints are retained;
partial matching is additionally bounded to 1,000,000 recursive
comparisons per operation. Wrapped heterogeneous lists remain
unsupported in the live evaluator. This is not native's in-place
mutation optimization or the full storage/loot/selector contract.

`tools/reference/storage_filter_fixture.calx` reproduces 33 native
edit outcomes and 11 path queries using two synthetic real
CommandStorage compounds. Build as `src/rig/port_storage_filter_witness.calx`
using the pinned compiler and remove the copied source afterward.
Native TSV SHA-256:
`9be8776be8a4bdb20d5c07757887cb0074e087ef357092e70df7d107596623ee`.
Native binary SHA-256:
`02fac27bf06abf8033c67955311b7e5ffd8a0ee96d8b44dddd34ec19291517f1`.

StockStorageFilterTest verifies all 33 native counts/error keys and
missing-prefix diagnostics, 32 exact full post-edit logical NBT
states, and 11 exact read results/errors. In the remaining native
fixture a first matched list has already acquired one new value
when the next matched value fails expected-list. Java intentionally
keeps the complete prior staged state instead of retaining that
unsaved native partial mutation. Both report the same error.

StockCommandStorageFilterOwnerTest runs all 33 edits and 11 queries
through the actual exclusive saved-data owner, plus a filtered
function argument lookup, unsupported heterogeneous edit and
permission-1 refusal. It verifies 24 exact committed rescue batches
(including two initial saves), same source and sibling contents in
memory and disk, no file change/journal for refusals or no-ops and
exact cold replay of the deleted temporary namespace. All earlier
ordinary-path, native-owner, stale/readonly/malformed owner and
NbtPath reader regressions also pass with Java assertions enabled.
No new performance, official client, ABI or complete #1788 claim.
