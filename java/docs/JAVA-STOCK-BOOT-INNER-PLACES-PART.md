# native stock boot REST file-places subpart

Source: native CAL-1819 (#1766) `pack/data.calx::Data.of_stretch`,
`write_places/read_places` and `server/boot.calx::write_rest`.
For a held disk data archive the REST files presence bit precedes
two native length-prefixed byte arrays: one 12-byte little-endian
row per sorted file (name length u16, method u16, compressed offset
u32, compressed size u32), and the concatenated raw UTF-8 names.

Java's existing pinned local inner server JAR places owner used
a Java-local modified-UTF/size/CRC row format and a boxed span set.
It now owns the actual native files subpart for that **same local
inner archive**. Its existing authenticated central/local ZIP
index keeps one sorted immutable file view, sorts by the native raw
unsigned UTF-8 name order, and copies the verified name spans
directly into the compact native body. Cached in-memory payloads
lend independent byte copies. The held disk view checks the native
row/name bounds, method, ordered valid UTF-8 names, unique inline
spans and actual archive extent, with a sorted primitive span
array rather than a boxed set.

The full pinned outer/inner/Gson SHA checks, central/local header,
compressed-size/size/CRC checks and exact held compressed bytes
comparison before inflation remain unchanged. The existing fixed
physical cache file reuses only the exact independently recomputed
native body. Old-format, truncated, altered same-extent or missing
cache files are rebuilt from authenticated stock bytes, not trusted
to supply an offset or name. Memory-backed acquisition retains the
native false marker and does not serialize disk places. Existing
physical cache identity and replacement behavior are unchanged.
There is no new source file/path authority, registry, pack,
plugin, executable, network or download admission.

The native fixture uses the actual local pinned official outer JAR,
checks its known hashes and independently parses the inner JAR's
local-member extent (without the central directory) with native
`stretch_files`. `Data.of_stretch/write_places/read_places` then
write and read the actual physical existing inner archive and
native places. This proves the native format for Java's explicit
local archive, not reuse of a different native client-stretch
offset table or the entire five-part native boot.bin.

## native and actual physical Java proof

- 18,234 sorted non-directory members, 218,808 native row bytes,
  1,121,898 name bytes and a 1,340,713-byte complete subpart.
- Native and Java actual physical bytes SHA-256
  `4c0c9718ca133285e0964eaf3c63c1c4520ade18d11202787b864c08ed8c8fa1`,
  CRC-32 3,059,076,138.
- All 18,234 native actual warm archive members match their
  independent pinned ZIP reads. Java actual physical warm and
  memory-backed members match all **60,981,130 raw bytes**, with
  the same sorted manifest SHA-256
  `e88894adbe11fbff5481dfa9af6cb19a39c524ed48e5314cc545cd8aca311d5c`.
- The existing physical places inode/mtime do not change on warm
  reopen with the original outer path absent; the blocked-cache
  obstruction and false-memory marker stay unchanged.
- `StockBootFilesParityTest` validates truncated and same-extent
  changed offset cache regeneration and rejection of the altered
  compressed member even with the same physical inode/timestamp.
- `StockZipIndexTest` independently verifies all 19,142 ordered
  physical ZIP entries (including directories), 60,981,130 raw
  bytes and the original CRC/size and unread-member fences.

The frozen actual native result TSV SHA-256 is
`ae2935faa8042b2355f29103dd4a7a5c11a9c5c47cf522966d858a62ff38245b`.

## measured actual warm acquisition

`java/tools/StockBootPlacesBench.java`, Java 21.0.13.1, CPU7,
`-Xms500m -Xmx500m -XX:+UseSerialGC -XX:ActiveProcessorCount=1`.
Each variant first seeds its own physical cache, then six interleaved
fresh JVMs A/B/B/A/A/B perform 3 warmups and 5 measured real
`VerifiedVanillaBundle.openForBoot` calls with the original outer
path absent. Each warm result independently reads the same actual
stock world file outside timing and verifies its content hash.
The prior sources are from Java `1147567` with SHA-256
`3627c3fe68d3bf382ebca9600a0b8ef68f2a7a76362e68e5488bed3fd0828108`
(StockZipIndex) and
`97b9d9ab85282ad31dde27d746d6e8cc57d6447930e42bd1ec4dc5e16ef7e260`
(StockBootFiles). Only these two classes' families differ in the
comparison; VerifiedVanillaBundle and other dependencies are held.

| fresh JVM fork | prior wall ms | native places wall ms | prior thread CPU ms | native places thread CPU ms |
|---|---:|---:|---:|---:|
| 1 | 207.633 | 115.280 | 96.743 | 50.518 |
| 2 | 170.974 | 141.481 | 88.187 | 58.658 |
| 3 | 178.785 | 153.657 | 86.201 | 67.976 |
| median | 178.785 | 141.481 | 88.187 | 58.658 |

All three paired forks improve wall and CPU. Median wall falls 20.87%
(1.264x), thread CPU 33.48% (1.503x), allocated bytes
43,383,696 → 41,111,968 (5.24%), and actual physical places
1,523,051 → 1,340,713 bytes (11.97%). All six stock member
checksums are `30637723506a8d5f4d832b53b350a25f565edb069b35b4534dfab6b178b4100e`.
This is only the actual warm local archive acquisition, index and
places workload; factory initialization, whole startup, runtime
terrain and Java-vs-Calx throughput are not measured here.
