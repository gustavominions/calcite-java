# Native compact light snapshot owner

The actual native `CompactLight.of` / `to_wire` and `Layer.into_compact`
source in `src/world/light.calx` keeps immutable uniform bytes, mixed
Y-slices with zero/full masks, or dense data. The Java light engine
already held compressed `NibbleLayer` values, but each local
`ChunkPacket.Light` snapshot expanded all present layers to full byte
arrays and cloned those arrays, then cloned selected layer arrays again
for an independently marked snapshot.

The existing Java immutable light-data owner now freezes each layer in
a compact value. An owner-local dense array detaches once; immutable
sparse planes may be shared, horizontal Java rows detach their sixteen
nibbles, and uniform fills retain no per-layer byte array. The raw
snapshot constructor still detaches every caller array and retains
every raw mask, list entry, and length. Exact full raw arrays use the
native uniform-byte (including unlike nibbles) / zero-full-slice /
dense classification; short raw fixture layers stay raw. An
independent filtered snapshot shares its frozen values and keeps its
own lists and masks.

The public byte-array getters remain entirely defensive; edits to the
source owner, input or returned arrays, and filtered masks cannot
modify another snapshot. Encoding uses the original bounded
byte-array framing, expanding only as needed. The sixteen common
uniform nibble bodies are fixed private 2048-byte constants (32 KiB
shared), never exposed through a byte-array getter. There is no new
propagation, holder, peer, protocol negotiation, admission or
save-format behavior. In particular, absent/implicit-empty and
explicit 2048-byte zero layers continue to be distinguished by the
existing mask owner.

## Proof

Pinned compiler `d41d6e119a66983359184bdde464281da7c4debb`. Source hashes:
- `world/light.calx`: `8e2a95a473631d042e2285ea111f96305e55ff3fe8b86973633cdec789841196`
- `protocol/play.calx`: `f68171fa2b6f0a7522d7b92484a6e2f94b3027f956f4a0bc50d332d8d11cb366`

Reproduce from the same native source tree:
```sh
java/tools/reference/reproduce-native-compact-light-image.sh /path/to/pinned-calx \
  > /tmp/native-compact-light-image.tsv.gz
```

Uncompressed witness SHA-256
`58c0db2f3d8bffad85f490fe41fb6a45407d681a70e735eef5a6318cf2153915`.
Actual native compact/expand: 24 input pairs, 48 compact images,
86,050 exact raw bytes, independent masks, classification and native
mixed masks/retained lengths. Actual native `Layer.of`, `filled`,
`set` and `bytes`: 41 images, 83,968 more exact bytes. Includes the
native two-skipped-plane threshold; explicit zero, uniform unlike
nibbles, mixed/dense/short raw layers; owner edits and retained image
immutability. Java controls also exercise independent filtered
sky/block masks, maximum legal span, rejection of oversized or
inconsistent inputs, and defensive public getters.

Nine actual physical source columns in a held cross-region 3x3
cohort, previous complete and filtered snapshots across source
placement/removal and cold saved layers giving levels 14 and 15.
The unmodified production reference and candidate have identical raw
documents, full and marked packets and independently cold-decoded
outputs: SHA-256
`a3dfc8fbadf99ae3db7b40f941e8f48637546d39832835be79bdc959a5a56f4a`.
The active and cold packet representations retain their existing
distinct mask lifetimes; both are sealed, not normalized to one.

Eleven focused suites passed: ChunkPacketTest (upstream packet/mask
fixtures), HorizontalSavedLightTest (28 native cases),
SparseSavedLightTest (32 cold physical layers), LightArrivalBatchTest,
LightChunkReplacementTest, SavedLightingWorldTest (435,400 native
bytes), WideFullLightingStorageTest, BlockLightLayerStoreTest,
SkyLightLayerStoreTest, PersistentBlockLightTest, and UniformFlatLightTest
with pinned surface/feature exports (15 pristine FULL requests, 18
guarded fallbacks, 194,203 packet + 264,713 FULL NBT + 32,022
physical storage-only bytes exact).

## Measurement

Same JDK 21, one CPU (8), fixed 256 MiB heap, three fresh original
and three compact JVMs (ABBAAB), 120 warmup passes per phase over
12 column images with 26 layers. Eight measured batches in each
phase of 24 passes, 288 operations/batch. Mix of ordinary dark
sections, full sky, horizontal/sparse transitions, sparse and dense
block light, one all-dense column, and one skyless column. Full and
filtered raw packet outputs for every fork are identical,
SHA-256 `e5e3dd8b07e9107679e5287a22d2223fba6c841475079bf9840bcf63adc11430`.
Every batch is recorded in `evidence/native-compact-light-java-ab.tsv`.

Median of fork medians:

| Phase | Elapsed A -> B | Thread CPU A -> B | Allocated bytes A -> B |
|---|---:|---:|---:|
| Create snapshot + filter | 16.706 -> 0.906 ms (18.43x) | 7.661 -> 0.874 ms (8.77x) | 34,008,432 -> 3,870,960 (-88.62%) |
| Create + filter + encode full/selected | 29.320 -> 22.015 ms (1.33x) | 14.898 -> 9.514 ms (1.57x) | 99,473,904 -> 72,355,712 (-27.26%) |
| Repeated full/selected encode only | 18.833 -> 18.503 ms | 9.996 -> 9.442 ms | 65,543,856 -> 68,484,912 (+4.49%) |

Every compact fork median beat every original fork median in the
first two phases for elapsed and CPU. The encode-only timings overlap
and do not justify a speed claim; compact mixed/horizontal images
expand transiently for this phase, so allocation rises modestly.
Per-image retained payload across the 12 complete images fell from
608,256 to 138,656 bytes (-77.20%); selected logical payload from
155,648 to 34,640 (-77.74%), shared with the original complete
images rather than copied. These are data payload sizes, excluding
object metadata and the bounded shared constants.

This is a Java-vs-Java local light-data snapshot/filter improvement,
not a whole-server, network throughput, or native-vs-Java latency
claim.
