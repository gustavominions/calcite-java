# native frame tree receipt on locked existing-anchor replacement

Native `MapData.read` owns two independent JavaHashMaps: saved banner
positions and saved frame positions. The latter uses the canonical ASCII
`frame-x,y,z` key, not a transient entity ID or packet marker key.
When several keys collide, its root-to-front ordering and every
red-black link are native runtime state; rebuilding a live frame index
from packed order can change its structure.

The existing pinned native marker table engine now has a separate
immutable frame receipt, with the actual frame key domain and existing
256-row limit, retained capacity, chain and node links/colors. Both
receipts are independent nonserialized state. The frame table cold
read inserts exact raw canonical anchor rows in their original order,
including last-wins duplicate positions. Existing frame replacement
updates the existing row with new entity/rotation while retaining its
native key and exact table structure. Existing list-only growth uses
the same engine under the same old proof and reservations. The physical
cached before-image CAS compares the actual receipt, not a reconstructed
table whose visible NBT rows happen to agree. The existing bounded
raster owner retains its list-only frame receipt as well.

The newly admitted tree source is only the actual canonical **locked
tracking** map with no banners, at existing saved physical frame
anchors. Its existing selected source, fixed sidecar, actual same-level
recipient and frame anchor/identity receipts are unchanged. It does not
admit a frame tree into unlocked physical raster, a mixed banner/frame
tree, destruction/unload semantics or new anchor growth. The existing
reservation gate explicitly refuses *any* new anchor in a tree, even
when the saved table has spare row capacity. No new recipient, reader,
ticket, sidecar authority, arbitrary marker key or larger cap is added.

## pinned native frame structural evidence

`StockFrameTreeIndexTest 12` and `StockFrameTreeIndexTest 256` /
`java/tools/reference/check_banner_index_tree.py CALX_CHECKOUT JAVA_TABLE`
compare actual canonical frame keys against the unmodified pinned
Calx `d41d6e11` `runtime/calx_jtable.c`. All chain keys, capacity and
every tree node's parent/left/right/color are compared in each step.
The same two actual physical anchor keys are replaced across two cold
generations; the exact saved order reconstructs a fresh native tree
on each cold read.

* 12 rows, capacity64: **18 operations, 4,006 bytes**, SHA-256
  `5615e85f023a84f1ee6fed8664113a0da9860df41b15bb1385f369972e33014f`.
* 256 rows, capacity512: **262 operations, 313,444 bytes**, SHA-256
  `8f4c381b8fca9cb42504440274c72c4adf09873e3a36e0f2ae4c13a3b9668c8c`.

The previous native admitted list-only 256-frame growth trace remains
exact (250,264 bytes, SHA-256
`24435fffc01905aff47ffdc4c0fe82c625bc16b1882fc9d096d3cdabe7ba0422`).

## actual locked frame owner and cold rescue

In two disposable Overworld physical entity sidecars, the 12-row
tree and the full 256-row tree each update two existing fixed
anchors through the real frame callback: old entity IDs500/501
→101/102, then after actual cold re-admission →103/104. No new
anchor is admitted. A third physical anchor is refused in each
generation, including the 12-row map with room for 244 more rows.
The separate banner table remains absent.

Eight actual replacements, four third-anchor refusals, sixteen
exact live packet updates (two already registered same-level
sinks), two exact cold ordinary map packets, other-level silence,
and unchanged entity sidecar digests. Both physical map checkpoint
generations are recovered byte-for-byte. The folded-cold frame
structure is reconstructed by native order, and a same-packed-row
replacement with reconstructed links cannot pass the live CAS.
