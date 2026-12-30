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
