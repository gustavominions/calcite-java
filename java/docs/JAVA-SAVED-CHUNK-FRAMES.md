# Saved chunk outbound frame buffers

For compressed output, emit zlib directly into the private VarInt-prefixed
envelope instead of copying between an 8 KiB scratch array, a compressed
stream, and a separate envelope stream. Keep one exact-length byte array
for the original out.write(byte[]) callback; do not lend extra capacity
to an arbitrary stream. The explicit raw envelope also uses an exact array.
The two callbacks (outer length, then envelope), timing of validation before
either callback, compression format and level, decoder, and native compressor
lifetime are unchanged. No compressor state is shared across packets.

## Actual saved chunk frame benchmark

`SavedChunkFrameBench` creates disposable Anvil files, loads their FULL
chunks with `SavedChunkFeed`, and encodes the Play packet bodies before the
timer. The measured method is the production `TcpFrameCodec.write` with
threshold 256 on eight varying saved packets; the sink observes both original
output callbacks. Packet and frame verification, JVM startup, Anvil I/O, and
chunk serialization are untimed. No network/encryption costs are included.

OpenJDK 21.0.13.1, -Xms192m -Xmx192m, CPU 3, baseline `9b52d86` (codec
unchanged at `b33edc7`). Three interleaved paired JVM forks per shape, median
of the final sixteen round averages per fork and then median across forks.

| Fixture | Mean body → framed size | Allocated bytes per frame (baseline → candidate) |
| --- | ---: | ---: |
| Sparse, ordinary uniform skylight | 33,909 → 169 | 17,163 → 8,564 |
| Mixed, patterned light and mixed palette | 117,964 → 5,813 | 34,197 → 14,210 |
| Dense stress, high-entropy light | 117,964 → 104,091 | 574,792 → 358,409 |

Frame digests were identical in every JVM:
* Sparse: `1cdb8ba1b713c25ba8b612abe04537008d88213ca5049cf60d1cd8c9672dbf79`.
* Mixed: `08eb7d228dbda041656562cd25dab308c36e1b9bbdea6f15ec280bd3e83d50b3`.
* Dense: `9ecb185a8338d2287898c2ca9dc1f3ededbd3f7f48a394356e41b4b26031da0f`.

Zlib still dominates CPU on mixed and dense shapes. This change cuts
temporary allocations; it is not a new compression algorithm or a claim of
server TPS/latency gains. The independent old-encoder differential test
verifies zlib bytes, lengths and exceptions, no partial output on rejected
frames, and unchanged writes for throwing/reentrant streams. It covers
uncompressed/explicit raw/threshold-equal/compressed frames, 8 MiB inflated
length, and budgets at the exact compressed and envelope size.
