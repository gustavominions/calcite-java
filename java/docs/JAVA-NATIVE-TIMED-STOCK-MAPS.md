# Native timed written-past recovery: existing stock maps

CAL-3247 / #1838 at native 0a957126.
`storage.rescue.older_than_world` compares a nonempty actual ordinary
file's modified milliseconds strictly greater than the timed mark's
own modified milliseconds. `world.maps` names the existing map
`data/minecraft/maps/<id>.dat`; allocation uses a different
`data/minecraft/maps/last_id.dat` saved record.

This narrow stock recovery admits only an existing canonical
nonnegative int map filename (no alias or overflow), exact current
GZIP DataVersion/data and exact current MapData read/pack round trip.
Three stock dimensions, typed 16,384-byte rasters, canonical centers,
scale and flags are supported. No guest marks/unknown data, custom
dimension, malformed/normalized raster or fields. An optional frame
index is bounded to an existing locked tracking Overworld map, at
most seven exact canonical pos/rotation/entity_id rows, distinct
anchors, valid rotations and nonnegative saved identities. Those
are stored decorations, not authority to find or create physical
entities. A separate locked map banner-only shape is admitted:
one through twelve distinct canonical position rows, exact nonwhite
stock dye name (white absent), optional plain StringTag literal
at most 16,384 Java string units and no extra fields. Native
MapData.pack enumerates its stored position index; preserve the raw
row order and original GZIP bytes, never normalize or repack the
retained file. Mixed banner+frame, unlocked banner, arbitrary rich
label and guest marks remain out. The live frame/banner gates are not changed. No last_id or new/map
missing primary, arbitrary saved data, provider storage, mark-all
metadata, guest drawing/marks or external owner authority.

The existing timed-past.bin original raw digest gains a sorted,
checksummed maps section keyed by the exact validated filename.
Prior admitted formats remain byte-identical when map records are
absent. The original timed decision, current original/journal-only
acceptance, retained original requirement, matched kept file after
publication, exclusive world/level identity and staged durable
read-back/retirement are unchanged. A map-only recovery cannot
allocate or update the map index or the physical entity sidecar.

The disposable JDK21 fixture seeds three physical fixed frames and
three existing maps with nonzero typed rasters. The actual
LiveItemEntities fixed-frame receipt path, actual packet sink and
SavedWorldStart.checkpointStockMapFrames produce two physical
map-only checkpoints, six exact journal frames. Earlier/equal/later
actual mtimes apply the first two and retain the third. Private copy,
cold stock MapData read, exact raster and frame index/raw files,
complete first apply with resurfaced earlier bytes and later mtime,
and real interruption after the first changed map before the next,
resume with original journal/witness/kept files and unchanged
allocation index/entity sidecar. Separate source-shaped existing
plain raster records in all three stock dimensions prove the
read-only canonical map shape without invoking allocation or new
drawing. Twenty-four malformed/path/scope/unknown-current/retained/
before-image/witness refusals preserve the input. This is a source-
derived physical Java fixture, not a native binary or power-loss
claim.

The companion physical banner fixture prehydrates actual End banner
block entities using ordinary saved-world ownership, then opens the
existing world with its rescue journal. Three existing locked maps
cover tracking true/false, unlimited and scales 0/1/2; independent
saved player inventories perform native-shaped selected-hand use of
the actual blue and red banners. Two checkpoints capture six durable
map-only records, including insertion, removal and exact native
position-index order. The fixture snapshots the actual synced
journal prefix before unrelated orderly shutdown, checks that
shutdown preserved it and simulates interruption at that cut.
Earlier/equal/later native marker choices, private/cold reads,
resurfaced old bytes at later mtime and real interrupted first
publication all preserve the raw map before-image witnesses and
the existing allocation index and physical region. Nine additional
duplicate/white/unknown dye/styled/overbound label/unknown field/
bad position/overbound rows/unlocked banner refusals keep the exact
journal and physical maps. No change to native witness serialization,
no new writes or allocation authority. Other map formats and
generic/mixed journal origins remain out.
