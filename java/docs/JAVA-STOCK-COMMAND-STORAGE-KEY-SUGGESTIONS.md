# Stock loaded command-storage key completion

Native CAL-165/#1808 `src/server/network.calx` SUGGEST_STORAGE and
`src/world/command_storage.calx` `keys()` suggest IDs from namespaces
already read or made, not all the files under the world's data folder.
They use the native resource matcher and response ordering. A namespace
whose missing file was looked for has no keys; an existing loaded empty
compound is still a key until the native owner removes it.

The actual exclusive Java `SavedWorldStart.StockCommandStorage` now
returns a sorted immutable key list from its existing loaded namespace
map. It does not enumerate directories or load anything for completion.
The list is reused while the owner is unchanged; stamp changes and
actual committed namespace publication invalidate it. The existing
world thread and live/known lease are checked even for cached reads.
A namespace rejected by the existing malformed-file guard does not
become visible. A stale disk file cannot override the currently owned
keys; a fresh cold owner starts with no keys and sees that valid file
only on its first actual read. A bound selected loot lens read is the
same namespace owner as a direct data command read.

The `StockDataCommands` read-only key view is now connected to the
existing OnlineServer scalar completion dispatch. Only the actual
stock `/data get|merge|remove|modify storage` targets, nine existing
storage-to-storage from/string source forms, direct or projected
`execute if|unless data storage` and `execute store result|success
storage`, and `function ... with storage` compound accessor get
these hints. No generic entity/block/compute target, impossible
merge-string compound source, or unsupported preceding modifier is
admitted. Existing command, function, mutation and permission checks
are unchanged. The native resource matching is case-insensitive and
part-aware; canonical IDs are sorted and capped at 1000. No new command
tree node, data access, filesystem discovery, wire or plugin capability.

A native held path edit takes its numeric namespace stamp at begin
and commits a new immutable Java image at that same stamp. A key list
or scalar observed on its staged before-image must not survive that
commit. The actual read-only namespace version receipt now is an
opaque owner token, replaced both at stamp changes and actual image
publication. The selected numeric lens reuses a value only for the
same checked token; its native numeric stamp stays exact. Key cache
is invalidated at publication even where the numeric stamp is
unchanged. Detached readers without an owned version receipt remain
uncached. This fixes the split-stage observation without simulating
native in-place partial mutations or regional lending.

`StockCommandStorageSuggestionsTest`: 25 source-derived cases, all
three operator levels (75 exact checked range/choice/packet bodies),
18 existing target/source/condition/store/function routes and
supported nested prefixes, no lookup for unsupported and low-op cases.
`StockCommandStorageSuggestionsOwnerTest`: real previously saved
fixture/other/untouched/cap namespaces start invisible; actual data
reads establish visible keys, an empty loaded compound is included,
selected mutation/copy/execute count/typed store and macro compound
resolver consume the completed names. Same-stamp held removal refreshes
the key list and immutable version. Independently seeded 1003 real
keys, exact first-1000 completion cap and 32 unchanged-list reuse
controls. Missing/malformed namespace, foreign/closed lease, valid
external stale image and cold lazy reset preserve the existing owner
boundaries and physical bytes. The deliberately changed external
fixture becomes visible only after the new cold owner reads it.

`StockStorageStampLensOwnerTest` additionally observes an actual held
mutation at stamp15 before finish (value12) and after the same stamp's
commit (value21); the scalar reloads exactly once. The previous
32,768-cell ABBA allocation results remain 43,847,040 / 93,120 /
93,120 / 43,847,040 bytes. Actual `StockStorageLootLensOwnerTest` 20
physical selected drops and journal/cold controls also pass; thirteen
additional existing storage/selected-predicate/rescue regressions and
five other suggestion suites pass. These are source-scoped loaded key
hints and numeric loans, not complete native #1808 or #1788 revision
claims, and no native regional-lending or whole-server timing proof.
