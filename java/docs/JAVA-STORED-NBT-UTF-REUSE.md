# Reuse modified UTF decoding on the physical stored NBT path

Native source `0a957126`, `nbt/tag.calx::read_unnamed/write_unnamed`
and `storage/world.calx::read_gzipped/write_compressed`: an ordinary
saved level or data envelope is a named NBT root and the unread gzip
tail is not part of the NBT. The existing Java compressed root reader
already follows that exact bounded behavior. Per name or text string,
however, it allocated a temporary raw payload, length-prefixed copy,
ByteArrayInputStream, DataInputStream and that stream's private UTF
decode buffers. A wide saved compound pays this for every string key
and value.

Only the existing physical **StoredInput** now lends one private JDK
modified-UTF decoder per root. Its checked u16 length is supplied to
that decoder through a bounded two-byte prefix view, then the JDK's
normal readFully reads the exact declared payload directly into its
reused internal byte/char buffers. The original outer byte quota
check and consumption happen before this read. No mark/reset, extra
payload copy or new buffering/read-ahead is added to the gzip input.
The ordinary byte-buffer/named-array and network UTF branch still
uses exactly its previous implementation. No NBT format, name/list/
compound ordering, raw numeric representation, allocation quota,
tag/depth/byte/collection limits, gzip trailer semantics, physical
file authority or recovery policy changes.

## Native and cold evidence

`tools/reference/stock_storage_utf_fixture.calx`, built with pinned
Calx d41d6e11, writes the actual native binary and compressed roots:
a 12,000-entry wide compound with Unicode names and values, a
mixed-UTF and 65,535-byte max-name/max-value boundary compound,
native LevelData.write, and native WorldGenSettings.write.

`StockStorageUtfTest` compares all four complete native raw roots
(979,897 bytes), native physical gzip images and Java-generated
equivalent saved roots. The test's native witness SHA-256 is
`0c46c25b97646942439f779644f887a43b4c4c0d563bb1284cfcb8c39f363221`.
The actual ordinary level reader and two cold exclusive stock opens
retain the Unicode saved name, configured seed and uninitialized
phase; the two physical metadata images and file times do not change.

The independent unchanged JDK DataInputStream decoder is also used
for 4,622 complete string/name cases, including ordinary ASCII,
modified NUL, multibyte boundaries, malformed continuations and
Java's accepted noncanonical/unpaired forms. Those are Java
compatibility checks, not native malformed-string claims. Both
variants return exactly the same root or UTFDataFormatException
type/message; six incomplete payloads retain EOFException, and
the storage byte-limit type/message is unchanged. The valid root
with an unread corrupt gzip trailer and long random tail consumes
the same 1,034 compressed bytes in both variants. The baseline and
final candidate's full test transcripts match exactly.

The existing `StockGzipRootPersistenceTest`, `NbtOracleFixtureTest`
and `WireSelfTest` pass unchanged, including prior physical saved
RNG/metadata and strict packet EOF cases. The ordinary network parser
and validation were not optimized or extended.

## Scoped measurement

An initial reusable raw-copy buffer was discarded; the final prefix
view avoids that copy as well. Actual native wide gzip file reopened
eight times per measured batch, JDK21, CPU5, one active CPU, 180 MiB
fixed heap, SerialGC. Fresh JVM A/B/B/A/A/B, each two warmup and three
measured batches. All 18 batches retain the exact native raw root
hash (checked outside elapsed/cpu/allocation measurement).

| matched fork | previous wall / thread CPU ms | prefix view wall / thread CPU ms |
| - | -: | -: |
| 1 | 168.478 / 93.620 | 259.822 / 82.554 |
| 2 | 290.738 / 76.648 | 114.725 / 42.448 |
| 3 | 111.164 / 66.621 | 125.572 / 64.199 |
| median of forks | 168.478 / 76.648 | 125.572 / 64.199 |

Thread allocation per eight-root batch is 112,564,224→35,276,160
bytes (−68.6613%, one candidate batch had an additional 512 bytes),
saving about 9.66 MB per wide root. Each matched fork favors the
candidate thread CPU median, with median-of-forks −16.24%; pooled
thread CPU 75.259→63.242 ms. The pooled wall median is
168.478→132.453 ms, but only one of three matched wall pairs wins
on the busy shared machine. This establishes robust scoped
allocation reduction and favorable sampled CPU, not a reliable
whole-server or overall wall-clock speedup.
