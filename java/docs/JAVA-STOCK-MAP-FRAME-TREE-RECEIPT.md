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
tree, or destruction/unload semantics. The first replacement-only
slice explicitly refused new tree anchors; the separate reservation
continuation below admits an exact bounded growth case. No new recipient, reader,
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

## exact locked frame tree growth under existing physical reservations

An already admitted canonical locked frame-only tree can reserve a
distinct physical anchor through the existing shared pending-position
budget. The actual physical due callbacks still determine insertion
order, not the order in which owners reserve their positions. Native
capacity is at least64 for a tree, so there is no collision-triggered
early resize; ordinary 3/4 load growth and native tree split determine
its next capacity. The conservative bound includes every uncommitted
current reservation and the new position. If resize may occur, there
must be at least seven **existing** members of a current tree that
share one bin even at that largest prospective capacity. Native split
untreeifies a side of at most six nodes. Thus this witness tree survives
every intermediate split and every subset/order of those actual due
insertions; this initial conservative slice avoided turning an admitted
source into a previously unproved list-only owner. The new actual replacement is
still checked against the complete native receipt and physical before
image. No new source, reader, recipient, ticket, sidecar authority,
unlocked tree, mixed banner/frame tree or cap is admitted. The old
ordinary list-only reservation proof remains unchanged.

Pinned native C structural witness modes on `StockFrameTreeIndexTest`:

* `growth-split`: 47 saved rows, both actual distinct new positions
  are reserved in G1→G2 order, then native G2→G1 due insertion causes
  the threshold 48→49 and exact two-sided tree split at capacity128.
  Cold reconstruction preserves the actual native packed order.
  **50 operations, 28,839 bytes**, SHA-256
  `dac4294c0d5aff817db6de36c4d16f3284e75cecb01eb9eac80c0642f9c79a40`.
* `growth-full`: native 255→256 insertion at retained capacity512,
  then exact cold reconstruction. A competing 257th actual position
  cannot be reserved by the existing shared cap.
  **257 operations, 301,863 bytes**, SHA-256
  `1911fc183af82c9f0a661b9b218eb9625478ab2f3350e597e92051415606be66`.
* `growth-weak`: native index-only counterexample; the current
  48-row tree has 6 and 5 members in the prospective split bins.
  A raw native table insertion into the five-member side at 49
  untreeifies both sides (six each). The initial owner
  refused this reservation without publishing that result. The
  corresponding 47-row source permitted one reservation without resize
  but rejected a concurrent second crossing the previously unproved split.
  **49 operations, 19,210 bytes**, SHA-256
  `b625eddd02126b27694658685c2a54f07d886503d5556104b40b3aff52a5294a`.

The two new physical growth worlds use two independent actual
regional fixed-frame owners sharing the current map budget. A
stale prepared receipt and a due callback with no actual recipient
leave the map unchanged. In the split case G1 is reserved before
G2, but G2's actual due callback publishes its anchor first, then
G1 causes the exact native two-sided split and a subsequent marker
delta to the same already registered two same-level packet sinks.
In the full case only G1 obtains the remaining reservation; the
competing physical G2 is not admitted. The other-level sink receives
nothing, all physical sidecar digests are unchanged, and each
physical map's exact checkpoint is recovered byte-for-byte and cold
packet order is checked. Across these two worlds: three actual
growth anchors, six exact live and two exact cold packets.

## complete bounded canonical literal locked fixed-frame indexes

Both independent exact retained receipts now support every native
list/tree shape in the **canonical literal locked tracking fixed-frame**
source, within the same pre-existing combined raw row cap256 and actual
physical anchor reservation and CAS. This means collision-triggered
early resize, actual treeification, native split that retains a tree
or untreeifies a side, and coexistence of both native red-black tables.
The ordinary prior list-bin proof remains unchanged for the distinct
unlocked/rich source; guest/plugin marks, nonfixed lifecycle,
unlocked frame trees and rich trees remain refused.

The real locked literal source remains the exact same owner after
every native table shape transition, including after a cold read.
Therefore the early split-survival conservative guard introduced in
the initial tree-growth slice is no longer necessary for this source.
Before any tentative reservation, the actual shared current
pending-anchor budget still counts the raw existing banner/frame rows,
all outstanding distinct positions and the new position against
256. Both immutable native receipts independently preserve packed
chain order, capacity and live links, while the existing frame marker
insertion order and actual same-level packet sinks are unchanged.
The previous conservative collision-reservation tests are retained
on the distinct unsupported unlocked index source.

Pinned native C and corresponding actual physical tests:

* `StockCanonicalLockedFrameIndexesTest early`: eight existing
  same-bin list keys at capacity16, then three actual new anchors
  reserved by three real physical regional owners and due in the
  reverse order. Native ninth grows capacity32, tenth grows64,
  eleventh treeifies at64, with exact packed order and cold table.
  **12 operations, 1,291 bytes**, SHA-256
  `3b17b6c73c4d4066d7b2310f659558afbda1e9b0154043b736d016dfa9e4c809`.
* `StockCanonicalLockedFrameIndexesTest mixed`: map starts with
  240 canonical literal banner keys in a capacity512 tree and 14
  separate frame keys in a capacity64 tree. The actual independent
  frame index admits one replacement and two distinct new anchors
  to the combined total256. A third actual regional reservation is
  refused at the same shared combined cap. Every native banner and
  frame chain, link and color is compared in both independent tables
  and through cold reconstruction. **258 operations, 310,486 bytes**,
  SHA-256 `aa37870e0a80a3476026d9153779853f96737261eca49d31f1dcc639395e02e1`.
* `StockFrameTreeIndexTest growth-weak`: the previously conservative
  rejected 48-row frame tree is now an admitted physical case.
  Actual G2 due growth 48→49 splits both sides to lists; the already
  reserved G1 then grows the exact retained list to50, with exact
  native cold reconstruction. **51 operations, 20,065 bytes**,
  SHA-256 `07537bf234072140b17afbc46f481130836922a58777d2047964d81b7b28668a`.

The actual early and mixed owner worlds exercise five distinct
new physical anchors and one existing replacement, with eight
exact live and two cold packets, all six entity sidecars unchanged
and exact physical map rescue. The added weak-split world performs
two actual new physical anchors, with four exact live and one cold
packet, unchanged sidecars, no-receiver/stale controls and exact
cold rescue. No new audience, terrain authority, map allocation,
nonfixed destruction/unframing, or plugin marks is introduced.
This closes the bounded locked literal canonical fixed-frame
saved index domain, not all native hanging behavior.
