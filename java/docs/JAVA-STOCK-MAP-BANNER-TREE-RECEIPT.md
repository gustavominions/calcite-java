# native saved banner red-black tree receipt

Pinned Calx `d41d6e11` `runtime/calx_jtable.c` powers the existing
native JavaHashMap. A real tree bin's packed list order depends on the
root, parent insertion order, red-black rotations and deletion history;
it cannot be reconstructed by putting the packed rows into a fresh map.

This bounded port keeps the retained banner capacity, actual bin chain,
and each live tree node's parent/left/right/color keyed by its canonical
ASCII banner position. The transaction-local Java implementation directly
ports the pinned native rotate, insert/delete fixup, treeify, tree put,
tree remove, root-to-front, and stable bin split routines. Restoring an
existing immutable receipt reconstructs the *links*, never re-inserts or
rebalances the tree. It validates the root, bin-local links, tree ordering,
red-black invariant and membership. The signed spread hash and ASCII key
string order match native; there is no identity-address ordering in this
source key domain. A raw duplicate replaces its value without changing
any structure. Native one-/two-sided tree splits and the structural
small-tree removal predicate are preserved. Deletion retains actual
capacity; cold read creates a fresh table in the saved row order.
No receipt field is serialized.

The newly admitted mutation path is the existing actual **locked**
canonical literal banner-only item-on owner within the existing 256-row
family. The prior 257th tracked-count boundary was initially list-only;
the next bounded extension (below) admits its same native tree receipt.
A subsequent bounded unlocked source slice (below) admits exact native
ordered raster removals and the same existing guarded item-on turn.
The original managed physical frame source proof excluded trees;
the separate locked physical continuation below retains that proof
for every other index and source bound. Existing ordinary literal and strict display/copy
source gates, actor inventory, held banner proof, active recipients,
physical save CAS and checkpoint/rescue remain unchanged. No new read,
ticket, recipient, frame/guest authority or arbitrary key domain is
introduced. Existing saved-only native tree lock-copy retains the exact
receipt when its strict existing source permits it.

## pinned native evidence

`StockBannerTreeIndexTest --native-table` /
`java/tools/reference/check_banner_index_tree.py CALX_CHECKOUT JAVA_TABLE`
compiles the runtime C unmodified. It compares **every** live node's
parent, left child, right child, and red/black color, including the
actual chain root order, not merely the rows or final map hash. 430
operations include the physical prefix, cold re-read, distinct equal
signed-hash ASCII keys, one-/two-sided tree growth splits, value
replacement, repeated root/tail removal, untreeification and empty cold
state. Exact 754,277 bytes, SHA-256
`0a2b497f489cfca0eb407ec5e3bb22f8dee012dff6626649ddda67e00cee3183`.

## physical evidence

`StockMapBannerUseOwnerTest`: the real locked End map starts with eight
same-low-64-bin saved banner keys. Existing actual selected main-hand
uses trigger early16→32→64 growth and removals, then the real tree
insertion, a distinct physical same-bin banner insertion, original key
removal and reinsertion. Every actual source mutation carries the exact
structural receipt exercised by the pinned native C prefix. The two
already registered real carriers receive exact live insertion-order
marker deltas, independent of tree packed order. The physical map file
remains original until checkpoint, exact saved tree order survives
byte-for-byte journal rescue, and cold native reconstruction of ten
keys starts afresh at list capacity64 rather than retaining the live
tree. The actual cold packet retains the raw saved marker order.

Across four locked physical worlds and the prior cold boundary removal,
43 actual ITEM_USED. Previous unlocked raster, counted 257th boundary,
near-limit list-only growth, other marker sources and ordinary gate
controls remain unchanged.

## native unlocked tree raster and item-on continuation

The same canonical literal banner-only family (at most 256 rows) now
has native `check_banners` during an actual admitted non-ceiling raster
turn. The saved index and live decoration order remain independent.
Native first collects the gone keys of one sampled X/Z column in its
*current* JavaHashMap iteration order; it then removes those keys in
that order. A removal may move the root to front or untreeify before
the next column. The Java staged raster keeps that current immutable
receipt through each group, then gives the ordered removal sequence
to the physical map CAS, which applies it again against the exact
cached before-image and compares both packed rows and tree links.
Unordered multi-key tree replacement and duplicate keys are refused.

No new recipient or terrain authority is introduced. A tree raster
requires an existing registered ordinary actual drawing carrier,
matching active physical draw guard, and the established local
banner-check capability for non-ceiling terrain. Every potential
ordinary hand drawer must retain that proof. Guest/explorer/alternate
map sources, physical frames and rich/dynamic labels remain excluded.
The distinct 257-row boundary was kept separate until the extension
below.
Any unknown sampled state aborts the complete staged cut; no partial
marker or raster write reaches the saved map. Existing ceiling raster
does not check banners, and the receipt remains unchanged on its
already-supported stock pixel path.

`StockBannerTreeIndexTest --native-raster` uses the same pinned C
witness. It emits actual current group traversal and every retained
node's parent/left/right/color before and after native grouped
removals, exact cold boundaries, and the physical unlocked click
prefixes (list→tree and tree→tree). Native and Java match **116
operations, 40,188 bytes**, SHA-256
`4bb34afe4d8cd247aaf0bfea1ff88b58c4e0f2b0f669d24e0c4a8ae855a6c563`.

Actual End worlds in `StockRasterBannerCheckOwnerTest` sample six
same-X/Z groups with 26 absent keys and a provably different order
from filtering the initial tree. One final tree is retained, one is
untreeified, and both exact two-holder raster and marker deltas,
ordered CAS, checkpoint and cold rescue are checked. A reversed
order with distinct resulting receipt, an unordered multi-removal,
and a duplicate removal are rejected. An actual out-of-height late
group read aborts without publishing prior group removals; an absent
guard causes no pixel or banner reads or recipient update.

`StockUnlockedMapBannerRasterUseTest` adds two actual physical
selected-map clicks into the preexisting guarded owner, creating a
tree from a ten-collider list and inserting into an existing
eleven-collider tree. Both keep the exact native receipt through
drawing, existing two-holder cadence, checkpoint and cold rescue.
The five physical worlds together execute 25 prior gate refusal
controls, 120 existing FULL samples, and 90 changed pixels; no new
authority, tickets, readers or recipients are created.

## exact final-capacity tree tracked boundary

The same preexisting strict 257-row literal boundary now accepts an
exact retained native tree receipt, as well as its prior list receipt.
All existing conditions remain: 257 unique actual visible saved
ordinary banner keys, literal labels, no frame/guest/alternate map
source, strict existing registered ordinary holders, native tracked
decoration limit, unchanged old before-image CAS, and no broader map
display/copy, physical frame, rich label or arbitrary row cap.
Unlocked trees must still have the matching active ordinary draw
guard and existing local pixel/banner read capability.

Two canonical fixtures carry twelve keys in the clicked banner's
final low-512 bin, survive every native growth split, and start
with 256 visible unique keys. A real 257th insertion changes the
retained tree, a distinct 258th insertion is refused, the identical
physical banner is removable even at tracked count 257, and it can
subsequently be inserted again. Native cold read rebuilds the
actual table from its packed NBT order rather than retaining the
live link history. The pinned native C witness
`StockBannerTreeIndexTest --native-boundary` compares **1,038
operations, 1,498,843 bytes**, SHA-256
`b918ca0cd76b174e02a503bbece21f40ad8ed526aa4b11e0e0a30a91ada9148e`,
including the exact two physical fixture insertion/removal/cold
prefixes at capacity512 and complete final drains.

The actual locked End fixture refuses mutation without an existing
holder and when a current recipient holds an alternate map source.
The same two actual stock carriers receive exact marker order for
257→256→257. A separate same-tree tracking map with two live
player markers refuses adding a new key at 256 saved banners;
its physical file remains unchanged. The above-limit physical
same-banner removal is exercised again after cold rescue, with
exact byte checkpoint of both saved generations.

The actual unlocked nontracking fixture uses the already registered
selected carrier and guard, exact FULL local raster, existing two
holders and exact pixel/marker cadence. Another physical click
cannot create the 258th row; removal/reinsertion follows the same
retained tree receipt and keeps the raster intact. All prior
independent copy/display/physical frame limits remain unchanged.

## locked physical frame coexistence with retained banner tree

The native `MapData.read`, `tick_carried_by` and `pack` keep two
independent JavaHashMaps for banners and frames. The canonical
literal locked tracking-frame owner now admits an existing native
banner tree, preserving its exact retained capacity, chain and
node links through an actual frame replacement or growth. The
existing frame-anchor receipt, map's stock dimension, pending
reservation/physical map CAS, independent bounded list-only frame
index, combined raw row cap256, actual existing recipients and
checkpoint/rescue remain unchanged. This does not admit an
unlocked physical frame with a banner tree, rich/dynamic tree
labels, an arbitrary 257-row combined map, a frame tree, or
destruction/unload semantics.

`StockBannerTreeIndexTest --native-frame-tree` /
`check_banner_index_tree.py` drives two independent tables through
the pinned unmodified native C table engine. The exact physical
fixture starts with 254 visible literal rows and a capacity512
banner tree. A separate saved-frame insertion, actual same-anchor
value replacement, and distinct anchor growth leave every live
banner node/link/color and its packed chain intact. A cold read
reconstructs both tables using the actual packed order. Native
and Java agree over **258 operations, 307,658 bytes**, SHA-256
`7bcdf38bfda66fc08bcd9429aea00db03edd7f2a9d17d9a59f15e7e2049c2b94`.

`StockTrackingBannerFixedFramesTest` adds a true locked map in the
existing disposable Overworld entity sidecar. Two actual fixed
frames replace ID99 at its saved anchor with ID101 and reserve
then grow a distinct ID102 anchor. A third actual anchor cannot
reserve the 257th combined row, its original sidecar remains
untouched, and no additional recipient is admitted. The two
existing same-level packet sinks receive exact first and later
marker/raster packets, the other-level sink receives none, and
the cold packet takes the packed banner order rather than the
prior live marker order. The map's exact physical checkpoint is
recovered byte-for-byte; its cold tree is reconstructed instead
of spuriously preserving prior links. The frame CAS refuses a
replacement with reconstructed links even when the packed rows
coincide, and rich/unlocked tree or over-cap combined sources
remain refused.
