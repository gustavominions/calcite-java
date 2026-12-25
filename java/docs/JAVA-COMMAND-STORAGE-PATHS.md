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
paths and heterogeneous lists are deliberately outside this live
slice; the detached syntax parser recognizing their spellings is
not an execution claim. The native in-place partial mutations that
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
and unsupported paths and permission 1 make no saved change. After
closing and deleting only the temporary namespace file, cold rescue
replay recovers its exact final bytes and both original compounds.

Existing StockCommandStorageOwnerTest and CommandNbtPathTest passed;
the former separately exercises readonly, stale and malformed saved
data refusals with no replacement of the refused namespace. No
official clients, network requests, full original storage test or
performance benchmark is claimed.
