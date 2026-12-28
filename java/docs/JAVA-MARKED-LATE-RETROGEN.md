# CAL-3243: marked old neighbor's late decoration

Native source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`src/worldgen/generator.calx:late_data` carries the old generator's
changed blocks, final heights, queues and marks over the server's
latest compatible partial save. `parked_with` preserves its
below-zero marker until its target stage; `old_chunk_of` in
`src/worldgen/blending.calx` returns none when the save has no
`blending_data`. `scheduler.calx:goes_on_below_zero` tracks the
retained neighbor's own old stage; the `Job.Decorate` job takes
the below-zero restriction from its *center*.

The existing detached ordinary stock Overworld late-border owner
now accepts the exact narrower native no-blending shape: a currently
saved unlit FEATURES/INITIALIZE_LIGHT old body still marked toward
SPAWN/FULL, all 24 physical block/biome/noise-biome palettes, six
heightmaps, typed old times, canonical empty starts/ref maps, valid
native post-processing offsets and zero-delay saved work, no new
structure/entity/POI or historic upgrade metadata. No positive old
structure or blending-area source is admitted.

Only the actual matching structure-disabled noise Overworld
generator can issue an opaque marked late receipt for a requested
fresh center's adjacent saved neighbor (the neighbor's own feature
turn is skipped). The narrow cut accepts a block delta with
unchanged pending ticks/marks; it does not execute pending work.
Consequently valid saved offsets whose *own* processing is not
admitted can be preserved by this owner, while the existing
FULL/promotion guard remains unchanged. The storage owner checks
the actual issued receipt, raw before/after bytes, canonical
metadata, current world settings, exact physical slot, no POI/entity
sidecar (including an external stream or pending POI plan), no
rescue/provider handoff, and the currently permitted fresh request.
A generic late delta cannot impersonate the receipt. The existing
newer FEATURES→INITIALIZE_LIGHT/time-only rebase retains the
server's stage/times and old marker. A changed marker, terrain or
FULL owner wins and forces retry.

## Independent native adjacent-feature witness

The actual native adapter (source `6dcf75e82372b44e2650dee6a5202024a3050121`,
compiler `d41d6e119a66983359184bdde464281da7c4debb`, executable SHA
`7a74ea653b08e45a6477dd72496fd91b462386f1a8f7d64af0d88313cc347cb2`)
runs stock seed-42 fixed-plains `features` shared/final requests:
first decorate (0,0); then decorate (0,0) and (1,-1). Independent
native `carvers` outputs prove the first op leaves (1,-1) exactly
pristine (all 98,304 states, both WG heights, ordered marks, no
ticks/entities/POI). Five additional actual native carver rows
supply the fresh center's initially untouched adjacent terrain.
The next native feature turn changes exactly **39 above-zero block
states** in (0,0), retaining both WG and all four final heightmaps
and all 181 ordered pending marks. No block entities, entities,
ticks or POIs change. The four complete native binary outputs are
captured in `native-marked-late-retrogen.bin.gz`, and reproduction
`java/tools/verify_marked_late_retrogen.py` verifies the original
raw outputs byte-for-byte, not a Java-generated expectation:

| probe | raw bytes | SHA-256 |
| --- | ---: | --- |
| before features | 241,620 | b88fd377029a1a4687481b3f0edd3c1c60c2e81045d3520f707ce43d6f1adb5d |
| after features | 381,068 | 1587034239140513d232e388ea97a6aeb07f90b995afb77e96fee453579eac7d |
| first halo pristine carvers | 172,320 | b93522ec1967567e726949e8a4f81af6d5032486eafcaea5e0ef3113aeb59661 |
| additional pristine carvers | 88,088 | 0329ed4eabe386b3d3d8b270b552563d22dc2c6a2b7c70b380e22ff2ee628b9a |

The actual `MarkedLateRetrogenTest` uses these exact native prior
terrain inputs in independent physical Anvil slots; it authors
only the native-admitted marked, no-blending partial metadata over
the retained (0,0) terrain. Other physically existing dependencies
have actual stock terrain, and their own feature turns are not
replayed. The real Java fresh generator produces one center feature
pass and one opaque marked late delta. That delta and the fresh
center match the independent native dense states (the probe's
all-air-section convention), final heights and ordered marks
exactly. Existing unsupported processing of the native marks
remains **refused** for the old column's own FULL path.

The actual storage owner publishes the center (34,953 Java NBT
bytes) and rebases the late border (24,457 Java NBT bytes) on the
newer server-owned stage/times. Raw physical and cold rereads are
exact, all 223 other FULL slots remain unchanged, the prior marked
neighbor's own stage/pending work survives, and forged generic
receipt, withdrawn demand, stale marker and existing entity/POI
sidecars cannot write. The native executable probes prove the
adjacent plain feature output independently; they are not a native
whole saved-retrogen scheduler or native raw Anvil-byte comparison.
No general old blending area, positive structure/mob handoff,
arbitrary marked pending work mutation, or park-all-neighbor
scheduler claim.

## Latest server-only light retention

Native `region.calx:SavedLight.taken_from` takes the saved per-section
layers out of the old body, separately from `RegionChunk.light` (the
one gameplay brightness queries read). Native `generator.calx:late_data`
uses that **latest** saved light when it exists, or the older retained
feature body's saved-light fallback otherwise; `ChunkData.add_light`
adds boundary sections only if they hold a layer.

The marked late feature input above remains strictly without light.
Only after its opaque block delta was produced can the physical
server save receive a newer typed light cut. The latest body must
still be unlit, have the same full interior terrain and every
consumed metadata field, with only valid 2,048-byte light arrays
in ordered physical sections and optional light-only lower/upper
boundary rows. The rebase uses these latest sections and replaces
only the changed block-state containers and final heightmaps from
the proven feature cut. All light tags, existing pending marks,
times/status, marker, biome containers, unrelated section metadata
and boundary rows are carried unchanged. No light computation,
packet publication, admission of an already-lit or broad
initial-light source, or old-holder FULL promotion is added.

`MarkedLateLightRetrogenTest` repeats the independently checked
native 39-block feature cut with a real later physical save
containing five light layers: both arrays in changed-section 0,
an explicit-zero block layer in changed-section 2, and one in each
boundary section -5/20. The resulting 34,790-byte marked border is
exactly the expected raw Java document with all five 2,048-byte
arrays and 26 ordered section rows, 181 unchanged pending marks
and exact native terrain/metadata. The same 34,953-byte center and
all 223 neighboring FULL slots remain unchanged. Malformed light
length, changed terrain and changed metadata in the newest body
each win without modification; prior forged/withdrawn/stale
marker/sidecar and own-promotion refusal controls still pass.
Physical cold rereads preserve the entire raw result.

`java/tools/reference/reproduce-marked-late-light.sh` independently
extracts and compiles the **actual** current native
`SavedLight.taken_from`, `add_to`, `ChunkData.add_light` and signed
layer conversion functions, from SHA-pinned native source files.
Its deliberately narrow fixture uses only the fields those
methods touch, not a full native scheduler. It reproduces the
same five native FNV-1a-64 hashes, checked by the Java test:

| section | block FNV64 | sky FNV64 |
| --- | ---: | ---: |
| -5 | 18065668452877611813 | absent |
| 0 | 6951834552101421861 | 1866184142881370917 |
| 2 | 2937223237197546277 | absent |
| 20 | absent | 17152617439312397093 |

All lengths are 2048. Native row output SHA-256
`69e6e5eba9f4288dd7da610349f2cf2bcb401cc2ad399dbf849fb00375db6549`
(compiler available for this exact extraction:
`34c6db6258fa`). The earlier independent native plain feature
witness and actual Java physical save controls remain unchanged.

## Initial retained light and native all-or-none fallback

The bounded marked no-blending late owner now also recognizes the
initial physically saved light shape. Native `RegionChunk.saved`
stores those layers as `saved_light`, not the region's live
`light` used by brightness queries. The stock detached feature
pass still reads only its actual saved terrain/biomes/queues;
the validated initial arrays remain opaque section metadata.
The original independent plain feature result, 39 above-zero
changes and all 181 pending marks, is therefore unchanged by
their presence, including in changed block-state sections.

Native `late_data` selects the entire latest saved-light cut if
any valid layer exists, **including an explicit all-zero array**.
If no latest layer exists, it selects the entire previously
retained cut. It never merges the two per section. The Java
physical rebase now implements that exact rule for the marked
no-blending owner. Latest-only, initial-only, and initial-to-latest
updates have the same exact raw source/metadata/receipt/CAS
constraints as above. In the fallback case, the only additional
fields restored to the latest source are the initial raw
2,048-byte arrays and their light-only boundary rows. The block
delta is applied only to actually changed block-state containers.
No retained layer is interpreted, sent, propagated, or used to
admit the marked neighbor's own FULL processing.

The existing native source-extraction script's optional
`fallback` argument also compiles the exact latest-selection
expression from native `late_data`; it retains the original
default output/hash unchanged. With the prior five known layers,
the native latest-no-array case returns the same five hashes.
A latest source containing only explicit zero block light at
section 1 retains only that row (2048 bytes, FNV64
`2937223237197546277`), discarding every previous boundary and
interior layer. Combined native fixture row output SHA-256:
`4e747ee6e43f1dab73f162246ce1e224e580341d839f4038de9de78322809e0b`.

`MarkedLateLightFallbackTest` runs three complete actual
physical fixture pairs with initial five light layers:
unchanged initial direct publication, replacement with the one
latest explicit-zero array, and a latest save with no arrays
falling back to all five initial arrays. Each has the same
34,953-byte fresh center and independently exact native dense
terrain/marks/final heights; all 223 other FULL slots are
unchanged and cold reopens retain the entire raw border. The
direct FEATURES border is 34,782 bytes, replacement newer
INITIALIZE_LIGHT is 26,522 bytes, and newer fallback is 34,790
bytes. Forged/withdrawn/stale-marker/existing sidecar and own
promotion refusals still hold. This closes only the
shape-validated no-blending marked late-light family, not
general late light processing or arbitrary old blending areas.

### Earlier reached-target marked stages

The shape-validated marked late owner previously required its retrogen
marker to name SPAWN or FULL. Native `ChunkFormat.has_features` also
admits the earlier INIT and LIGHT target, whose already-decorated
parked data is a valid feature border. The marker remains valid only
while the physically saved status is strictly below that target. In
particular a marked FEATURES save cannot itself target FEATURES.
Neither an earlier target nor a reached marker grants authority over
the old column's own initial-mob processing (`has_spawned` is false
for both targets), post-processing, lighting, or promotion.

The native `parked_with` status calculation is
`max(part_way_status(decorated), saved_status, newest.status)`. It
writes the retained marker only when that result is strictly below
its target. The sole newly admitted marker removal in this bounded
unlit adjacent owner is an initially marked FEATURES source targeting
INIT whose independently newer physical body is exactly
INITIALIZE_LIGHT, without the marker. Arbitrary marker alteration,
premature removal, retention at target, or changed unowned metadata
still fails the storage CAS. The marker-free latest body must pass the
same typed terrain, biome, height, queue, light array and empty
structure/entity checks. No saved neighbor is advanced by this owner.

`java/tools/reference/reproduce-marked-late-stage.sh` extracts the
pinned native status methods, `parked_with` status and marker branch,
and exact native builtin stage names; it independently executes five
transition rows with the native compiler. The row output SHA-256 is
`01ed05eeb4e43fd5c13389ce4febb08a9aa01acc6f1a808a9f60df5d3474c816`.
`MarkedLateEarlyRetrogenTest` exercises these same five physical cases:

| Initial | Target | Latest | Marker in latest | Border raw bytes |
| --- | --- | --- | --- | ---: |
| FEATURES | LIGHT | INIT | yes | 24,458 |
| FEATURES | LIGHT | FEATURES | yes | 24,450 |
| INIT | LIGHT | INIT | yes | 24,458 |
| FEATURES | INIT | FEATURES | yes | 24,461 |
| FEATURES | INIT | INIT | no | 34,637 |

The final case starts with the previous independently checked five raw
saved light arrays and a latest source that contains none; the native
whole-cut fallback restores those arrays and both boundary rows while
leaving its exact reached-marker absence unchanged. Every pair uses the
same 34,953-byte fresh stock center, the independently captured 39
above-zero native changes, exact native terrain/biome/height/mark rows,
223 physically unchanged FULL slots, and byte-identical cold reopen.
No owner mob/feature/lighting processing, sidecar creation or new
promotion was enabled. Wrong marker transitions and the previous forged
receipt, withdrawal, stale marker and physical POI/entity sidecar
refusal controls remain active.
