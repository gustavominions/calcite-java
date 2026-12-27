# Stock command-storage namespace stamps and numeric loans

Native CAL-802 / #1788 `src/world/command_storage.calx` stamps a present
namespace once on its first read, not a missing file merely looked for;
`set()` stamps its namespace even when the value is identical.
`change()` stamps the held namespace before applying a path edit, even
where the edit fails or reports zero, and, for a missing target, calls
`set()` only for a nonzero edit or `always`. Native `server/network.calx`
`lent_world` shares unchanged namespaces between lends and replaces
changed ones. These stamps are internal to the loaded world, not part
of the saved NBT.

Java's actual exclusive `SavedWorldStart.StockCommandStorage` now keeps
that namespace stamp lifecycle for admitted stock data. Its immutable
namespace images and original durable publication/failure fences remain.
An owned held path edit receives a stamped before-image cut; completing
that cut requires the matching namespace version, same owner, unused
receipt and existing lease. A failed/no-op path attempt still invalidates
that held namespace's local lens, but no staged partial mutation reaches
storage. A successful missing-target edit or root set increments on
acceptance. A physically failed set cannot publish a new immutable image
or its accepted-set stamp; a stamp already taken for a held edit attempt
stays conservative. Identical accepted images still elide disk writes;
a local empty `always` set does not manufacture an unnecessary file.
Native malformed-file partial loading and partially-mutated in-memory
path failures are **not** simulated by this durable Java owner.

The existing read-only `CommandStorageReader` can expose the real
namespace stamp and an opaque immutable-image version receipt. Every
receipt check also validates the actual world owner/lease and lazily
resolves that namespace; detached readers have no version receipt and
retain the old uncached behavior. A held staged edit takes its native
stamp at begin, but can publish a new immutable image at that same
stamp. Each actual image publication changes the version receipt as
well. A read between begin and finish therefore cannot cache the old
image under the committed version. `StockDataCommands` uses
the typed edit cut for its existing remove/modify and execute-store
paths (root merge still calls the existing root set only on real
change, and source evaluation remains first). The selected stock
`StockBlockLoot.LensPredicates` storage numeric provider now lends the
cached immutable scalar for the same namespace version; an altered
stamp or committed image re-evaluates the exact existing typed path. This is a scoped
numeric value loan, not native general region-wide map/scoreboard
lending, plugin capability or new command authority. No new execution
path, wire, permission or registry admission is introduced.

`StockStorageStampLensOwnerTest`: actual saved owner source-projected
stamps 0..15, same-stamp committed-image observation and refresh, missing/known lazy loads, no-op held edit/root merge/root
set, missing target/delete/always-store, independent namespace, late
failed staged edit byte preservation, stale receipt and physical stale
image refusal (no external overwrite), unversioned fallback, cached
foreign and closed-owner refusal, three cold reopened namespaces. A
32,768-cell numeric wildcard on the real owner with 20 warmups and
40 measured calls in each ABBA interval compares direct path traversal
with a stable stamped numeric loan. Both direct runs allocate
43,847,040 bytes and both cached runs 93,120 bytes (99.79% reduction),
80 direct traversals versus zero unchanged-stamp path traversals after
warmup, exact `OptionalInt.empty` fallback. These are scoped thread
allocations/operations, not a wall-time, whole-server TPS or native
performance comparison.

`StockStorageLootLensOwnerTest`: unchanged physical selected-block
loot route performs 20 actual mining/drop results, 11 exact storage and
7 scoreboard journal writes, failure/refusal/physical cold results.
An additional actual selected block-table loan using a counted view of
the same stamped owner repeats 32 stable rolls before and 32 after a
real value edit; each stable group performs no additional numeric path
reads, the changed group refreshes, outputs exact stick/emerald and
consumes no RNG. Thirteen other storage/filter/mixed/primitive/pretty/
string/count/store/selected-lens/predicate and rescue owner regression
suites passed, including native source feedback, physical journal and
cold image controls. #1788 remains partial because full regional lends
and native partial mutation publication are not ported.
