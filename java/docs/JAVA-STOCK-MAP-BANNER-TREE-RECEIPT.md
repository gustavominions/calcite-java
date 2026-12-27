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
family. The prior 257th tracked-count boundary remains list-only.
Current unlocked raster drawing and its multi-banner removal ordering
stay list-only; the existing managed physical frame source proof does
not admit a tree. Existing ordinary literal and strict display/copy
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
