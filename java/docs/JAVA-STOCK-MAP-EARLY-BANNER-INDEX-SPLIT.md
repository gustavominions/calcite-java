# native early collision list split

The existing retained native ordinary banner index now follows the
collision-triggered growth branch of pinned `d41d6e11`
`JavaHashMap.treeify_bin`. Generated native list put calls it on an
incoming ninth (or later) distinct key in a list bin. Below 64 bins the
runtime doubles capacity rather than making a tree. Only at 64 or more
bins does that branch actually treeify, which remains unadmitted.

The immutable live receipt holds capacity and actual packed chain order.
Replacement changes the value at the same key in place. A new key appends
to its actual bin tail. If collision growth is needed, the stable split
preserves relative order in the old bin's low and high halves. The
ordinary size threshold is checked after the collision branch, as in
native generated put. Deletion still neither shrinks nor reorders bins;
the actual saved raw ListTag still contains no capacity field.

An early step can leave a list bin longer than eight after splitting.
Reconstructing it with Java HashMap puts at the retained capacity would
incorrectly trigger a resize or treeifying insertion before the next
actual source operation. The receipt therefore preserves explicit ordered
list bins and validates their order/unique keys; a native tree transition
is refused *before* any mutation. Cold read starts at zero and repeats the
exact admitted insert/split flow in the actual saved raw order. The
existing managed physical frame gate, canonical ordinary banner-only
source, live/cold marker separation, exact CAS/checkpoint, recipient and
item-use/raster capability gates remain unchanged.

## evidence

* Actual locked map-on, eight saved keys in one low-64 bin, two already
  registered real holders. One physical clicked ninth banner grows
  16→32; removal retains32; the same next actual addition grows32→64;
  removal retains64; another ninth would now treeify and is refused.
  Four successful ITEM_USED and exact live marker packets, no new
  terrain/recipients, durable net unchanged row bytes, cold table16.
  Total four physical locked worlds: 36 actual main-hand ITEM_USED.
* Actual ordinary End non-ceiling held raster: native cold map load
  creates a nine-long early-split list at32, exact scan removes all
  nine missing banners in the sampled block/chain order. Two holders
  receive the exact rectangle and marker delta; live empty index retains
  32, saved field absent, cold index0 and byte-exact journal rescue.
* `StockMapBannerUseOwnerTest --resize-banner-table` /
  `java/tools/reference/check_banner_index_resize.py`: pinned native
  C runtime compiled unchanged; 558 exact operations (ordinary growth,
  retained removals, cold/read, both all-same-bin and mixed low/high
  collision-driven splits), 440,203 bytes, SHA-256
  `693cecb36633a641d39376229a3fc9b4c4a4a882f94f7ea63782d4090b6baa5b`.

No red-black tree order or additional physical/guest map authority is
implemented by this slice.
