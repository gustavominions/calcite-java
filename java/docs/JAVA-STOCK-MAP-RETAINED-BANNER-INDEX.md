# native retained banner table receipt

Native `world/maps.calx` uses a JavaHashMap banner index independent of
the live decoration insertion order. Native cold read inserts in the raw
saved row order (the last duplicate value wins), native pack enumerates
the current bins, and native removal does not shrink capacity. The
`d41d6e11` Calx runtime threshold is 3/4 of the bins, starts with 16,
doubles at threshold and stably splits list chains. A ninth incoming
same-bin entry may force an earlier resize or treeification.

The existing ordinary canonical banner-only owner now retains an immutable
`StockBannerIndex` receipt: actual current capacity and packed row order.
The ordinary MapData/SavedContents codec writes **no new fields**. Its
existing source constructor cold-reads the raw rows with the native
allocation/insertion proof. Each actual mutation carries the exact
retained table through the existing map CAS / pending checkpoint owner;
the before-image and after-index receipt must agree. At insertion time the
live table is recreated explicitly at its *retained* capacity and the
exact prior packed chain order is checked. The accepted list-only path
rejected a ninth collision before *any* native insertion in this initial retained-table slice (see subsequent early collision split witness); both initial
read and later growth prove every actual source bin, not only a final
size-derived bound. It supports all ordinary load-driven sizes through
512 bins for 256 unique rows (existing map projection bound; not the
native possible 257th tracked marker). Removal preserves capacity even
when all keys disappear. A cold re-open derives a fresh native table from
the actual packed raw list, not the prior process's capacity. Saved/live
marker order and the raw saved names remain separate as before.

The retained index is used when the raster publishes banner removals or
independent pixel changes as well as for existing actual item-on toggles.
Existing frame packing and lock-copy keep an exact carried banner receipt
when source-proved; old unproved/read-only data do not manufacture a
capacity. The existing frame/managed drawing gate remains its previous
tracking/frame/banner bound, independent of the broader ordinary
banner-only index. Neither actual frame authority, item-use gate,
recipient registration, held chunk capability, map source/physical
checkpoint access, new ticket, or guest/rich-label behavior is widened.
The subsequent early-collision split is a separate list-only extension. No tree bins, arbitrary noncanonical
row or 257th map marker is claimed.

## native and physical evidence

`StockMapBannerUseOwnerTest --resize-banner-table` emits 522 source
mutations: exact 256-key growth through 16/32/64/128/256/512 bins, stable
removal to twelve without shrinking, raw packed cold re-read (new 16-bin
table), reinsertion/resize, removal to empty and insertion at retained
capacity. The Python
`java/tools/reference/check_banner_index_resize.py CALX_CHECKOUT JAVA_TABLE`
compiles pinned runtime C unchanged and compares its generated list put/take
and stable native resize/split order. Exact **438,064 bytes**, SHA-256
`18b9fa7cf25e0ff8c883507b1c6d3f80cb0379afbcc10003eff6e261f56eea68`.

Actual physical locked map owner: four End/Nether tracking/nontracking
worlds, 32 main-hand source uses and ITEM_USED. Real saved 11→12→13
growth and removal/reinsert retains 32 bins at twelve rows and cold
reopens at 16. Real 255→256 nontracking marker growth, removal, reinsertion,
and refused 257th key; independent actual ninth-same-bin refusal. Two
existing carriers per physical world receive exact live marker order, while
the native retained bin enumeration is the exact durable order. Map
files stay their original bytes until checkpoint, cold rescue reproduces
the physical after-images exactly, and cold clients read the raw saved
marker order.

Actual physical non-ceiling raster owner additionally loads a 14 raw /
13 unique banner-only map, removes source-proved changed/missing rows
during its held scan and packs survivors using retained 32 bins, even as
cold state rehydrates at 16. Existing frame+banner, marker-only dirty and
rich ambiguity/refusal controls remain exact. No new terrain is requested.
