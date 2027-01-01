# ordinary map checkpoint handoff

Native `world.maps.Maps.take_saves` captures changed maps and retires their
dirty flags before the native `Network` owner hands each immutable
`Save.Data` image to `Saving`. Later map changes mark their own newer cut.
The Java stock map index/new-map transaction already publishes its index and
new record synchronously before returning the ID; that contract is unchanged.

The existing ordinary no-rescue/no-peer periodic serial saved-data lane now
also takes the already-authorized dirty physical map frames, rasters and
banners. It retains the original Java ancillary-file and map dirty order.
The worker never reads mutable map state. Only the owner accepts definitive
forced results, retaining younger dirty rows and restoring the unaccepted
suffix on a clean refusal. The level and old backup cannot publish until
the map receipt is accepted. Explicit checkpoint and stop still drain;
unknown identity or aliased files stay on the original synchronous route.

The asynchronous owner requires one exact regular, single-link file per
map and the unchanged held directory chain. A younger map edit still needs
a writable exact physical image: the held original inode or that row's
own verified, forced stage inode at the target, not an arbitrary file with
equal bytes. The exact stage, source and parent identities are rechecked
before the atomic move and afterward; ambiguous publication fences the
existing map owner. The owned stage creates no parent directories and does
not delete a substituted temporary pathname. No new guest, player, map
source, provider, rescue or replay admission is implemented.

`OnlineStockMapCheckpointTest` exercises the actual periodic
`OnlineWorldFactory` with eight physical current-version map records. Two
later world ticks and younger edits proceed while the serial lane is held;
another edit arrives after physical publication but before owner acceptance.
Metadata and its backup wait for the exact receipt. A physically
substituted same-byte inode and directory are refused, the accepted prefix
is retained, exact source restoration retries the dirty suffix, and an
aliased file retains the former synchronous route. Both final worlds
reopen their eight exact map records under the existing cold owner.
The direct native source path is `src/world/maps.calx` (take_saves) and
`src/server/network.calx` (Save.Data submission); the pinned
`tools/reference/stock_map_checkpoint.calx` companion replays the same
pixel changes against this actual native Maps/Saving owner and compares
complete uncompressed physical map records.

The first native run exposed a preexisting physical codec difference:
Java inserted `dimension,xCenter,zCenter` in NBT declaration order, while
native `MapData.pack` enumerates a default JavaHashMap
(`zCenter,dimension,xCenter` in the simple shape). The stock packer now
uses the same insertion/table semantics for every present optional key
and the known banner/frame row keys. Values, row order, optional payloads
and opaque unsupported rows/marks are retained. This changes the actual
saved map codec, not the validity of a map source.

The same pinned native executable (SHA-256
`50acdb9fa54bb69aa4f61cb5c25eaf6757abf4cb70ba15c1945808628d6d3344`)
now independently reproduces 16 complete real periodic map images
(two cuts over eight ordinary physical maps including scale, tracking,
unlimited, banner and frame combinations). A separate passive codec
fixture produces 16 more full native records, including locked maps,
opaque marks and the full eleven-field case. Total: 530,592 uncompressed
NBT bytes equal byte for byte. The pinned per-image lengths and digests
are asserted by the two Java tests. The passive fixture does not allow
editing locked/marked maps in the live Java world; their existing read-only
source/authorization behavior is unchanged.

## ordinary journaled existing-map cut

The native Maps.take_saves map records are independent
typed Save.Data images. Saving.hold / release can
take them as one complete rescue journal batch before
writing any target. The previous ordinary Java rescue
map owner wrote one journal intent and one file at a
time, despite already owning exact current dirty maps.

The actual synchronous SavedWorldStart.checkpointStockMapFrames
now selects a bounded existing canonical dirty prefix
under the already opted-in ordinary local rescue
(sync-chunk-writes=false) policy. The setting only
selects this ordinary grouped source; individual
map temporary-file and directory durability fences
are **not** removed. The prefix uses the original
Java dirty-map order, no new index/allocation owner,
no new map edits or authority. At most 32 maps /
8 MiB of held compressed data (source compressed
and target data each at most 120 KiB), with current
exact canonical complete envelopes and already-authorized
stock raster/frame/banner shapes. No new file,
alias, externally changed or unknown envelope,
managed/provider, custom map, or unsupported physical
identity is admitted to this cut. Such a following
row ends the prefix and retains the previous scalar
behavior. A no-op identical complete file does not
create a new staged intent.

Every selected changed map has the same original
regular single-link target/directory identities and
private forced stage inode checks as the existing
periodic map owner. The actual complete compressed
stage images are journaled in one ordered durable
frame before any target name moves. This scoped cut
requires a returned complete append receipt rather
than a checksum-only duplicate decision. Each held
stage and original source is checked again immediately
before its own atomic rename and directory sync;
the physical receipts are all verified before the
dirty cut is retired. A source append or later
uncertain move fences the existing MAP_DATA owner.
Any already committed intent stays available for
ordinary cold recovery; a later physical refusal
retains the full appended source. The original
new-map index+record family and no-rescue async
periodic lane are unchanged.

StockJournaledMapCheckpointTest exercises the real
existing map owner with eight canonical varied maps,
including known scale, tracking, banners and frames,
then three younger raster edits (11 dirty source
rows in two cuts). It observes exact unchanged target
files plus actual private forced stage bytes in the
complete journal before the first physical rename;
each ordered target then matches those exact bytes.
Default scalar versus grouped JDK21 JFR journal-file
metadata forces: **11→2 (−81.82%)**. This changes the
number of complete journal appends, not the target-file
fences or measured TPS. Both cuts' Java compressed
files, independent index/neighbor, and cold loaded
maps are byte-identical. The healthy final stop
barrier retires its exact already-drained source;
two actual halted JVMs (journaled before first
move, first map published) cold-recover the entire
cut from its retained frame. An actual identical-byte
substituted target inode after the first publication
is refused by the held identity guard, leaving later
maps unchanged and fencing clean retirement until
cold recovery. An unknown envelope and aliased source
keep their independent old scalar intents; the alias
and opaque envelope are not normalized.

Pinned java/tools/reference/stock_journaled_map_checkpoint.calx
uses actual native Maps.take_saves, Saving.open_journal,
Saving.hold / release, and Save.Data for both
cuts; its two native complete journal frames contain
11 map payloads whose decoded NBT bytes match the
actual Java source (181,809 bytes). Sixteen complete
physical output images across the two cuts match
byte for byte (264,632 raw NBT bytes). Native hash-map
iteration produces a different independent-map row
order from the existing Java dirty queue (observed
native first: 9,10,13,14,11,7,12,8; second: 9,7,8).
This port preserves Java's previous owner order;
it verifies independent map family/payload parity,
not cross-runtime hash-table iteration equivalence.
Existing new-map allocation recovery and actual
no-rescue online periodic map checkpoint regressions
remain exact. No hot-adoption, unowned map data,
arbitrary saved-data route or general retirement
behavior is claimed.

## Capture-only map generation

The same bounded ordinary journaled map prefix can now capture the exact
compressed map images *before* staging. Capture does not append a frame,
write a temporary or target, or modify the dirty queue. The bytes retain
the existing envelope, source identity and checks for each map; outward
access returns a copy. The group also belongs to one original map store,
rescue journal, journal tick and accepted store generation. No map IDs,
semantics, storage paths or physical identity rules are added.

The synchronous grouped writer consumes those same encoded bytes without
repacking. Its complete physical receipt belongs to that particular cut
and is accepted only once after all original target/forced-stage checks.
Acceptance retires a dirty map only if it still refers to the originally
captured map value. A later edit to the same map stays dirty. The
non-journaled asynchronous worker still encodes its own immutable data
off-thread, the non-selected scalar writer is unchanged, and neither can
admit this new group. Allocation of new map IDs also stays separate.

The fixture captures eight existing dirty maps at tick 29, edits three of
them before publishing that first cut, then captures and publishes the
three younger images at tick 31. Both complete sets match the scalar
fixture bytes, including the 181,809 uncompressed NBT bytes previously
verified against native by map ID. Mutating a returned byte array changes
nothing. A different journal tick and a stale accepted cut both refuse.
All targets, unrelated map/index, journal and directory names remain
unchanged until publication; the younger maps survive a cold reopen.
The existing two real interrupted JVM cuts, scalar fallback, grouped
journal retirement and asynchronous online map checkpoint are regressions.
This is not a native hash-map iteration order, unified autosave, new native
execution, or measured speed claim.

## Scoped result-source loan

`Network.make_menu_maps` lends the source map from `Maps`, derives the
locked or scaled copy, gives the original source back and only then
allocates the next ID (`src/server/network.calx:53255`). The existing Java
map postprocessing result path now follows that owner boundary. The
ordinary `StockMapStore` moves the exact cached source row out for the
scoped synchronous derivation and always restores it in `finally`.
This loan does not modify its saved source, dirty reference, established
physical authority, or accepted save generation. A missing source never
starts a loan. Until the original row is returned, the map store refuses
nested reads, loans, mutation, allocation and checkpoint capture/acceptance.
The original durable index-first new-map family writer and all menu
admission, lock/scale and saved-decoration checks remain unchanged.
Ordinary recipe previews still read the cache; they do not lend or allocate.

`StockMapResultLeaseTest` exercises eight physical saved sources, four
actual result derivations (including a new map itself lent for a later
copy), seven reentry refusals, a throwing derive and missing-source
refusal. It checks the real cache slot is absent only during the lease,
restores the identical original reference, and confirms that none of the
old sources or index is modified by the unsuccessful loan. Four physical
index/new-map journal groups preserve their existing order and per-map
bytes; a younger dirty raster remains live until its later checkpoint
and is exact after cold reopen. The native `stock_map_result_loan.calx`
reference uses the real pinned `Maps.read / lend / give_back / set /
take_saves` over the same eight original physical files and the same
four made results. All four newly saved native NBT envelopes match the
actual Java files byte-for-byte (66,079 raw bytes). Native `facts` also
shows every expected absence, return and subsequent allocation. Its
SwissTable-specific iteration order is not a claimed Java order; native
ordinary world-level `Maps.moved / restore` still lacks matching Java
level phase ownership. No world-wide map loans, unowned map allocator
or new authority are admitted by the scoped result lease.
