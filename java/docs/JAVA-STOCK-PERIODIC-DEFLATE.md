# Native reusable periodic terrain encoding

`storage.region.encode_cached_level` reuses owned scratch across encoded
region records, making a right-sized independent copy of each completed
stream. Native `server/chunk_jobs.calx` uses this owner for chunk jobs.
The existing Java periodic stock worker previously allocated a fresh
zlib encoder and output stream per row. One existing immutable periodic
terrain cut (at most 128 rows) now owns one level-six zlib session, reset
for each source. The growable byte scratch cannot exceed the admitted
row's maximum encoded bytes plus one detection byte, the fixed initial
512-byte buffer, or a previously permitted row's retained scratch. The exact right-sized returned bytes
never alias the next row. An actual output limit breach still refuses
before the first physical MCA write. The session closes on every exit,
including a lease/permit failure or encoder exception. No long-lived
thread-local buffer or native deflater, new physical admission, custom
codec, generated provider, save authority, or other compression path
changes. All existing reservation, identity, stale source, ordering,
lease, ordinary fallback and accepted-publication guards are unchanged.

`OnlinePeriodicTerrainReceiptTest <directory>` supplies 12 exact actual
physical FULL documents (before/cut/next, four existing slots across two
MCAs). The worker performed all four encodes before two physical writes,
independent reads and later turns stayed distinct, and cold metadata and
raw plus compressed physical bytes remained exact. The existing stale
first-region refusal accepted its healthy successor; restoring only the
old exact source retried the pending row. The existing injected third
encode refusal performed zero physical writes, retained raw MCAs and
level/backup, and retried/cold-read all four rows. A second final level-six physical run reproduced all twelve captured raw
file bytes. The unchanged
`StockTerrainEncodingBoundTest` also passed all 12 original raw/encoded
body and short-cap checks.

`java/tools/native_stock_periodic_deflate.calx` invokes the actual native
`encode_cached_level` and ordinary `encode`, with level six, on those 12
captured NBT inputs. Build with the pinned compiler (source must be
placed in the project module root `src/`, as the other native tools), then
run the compiled executable from the capture directory; redirect stdout
to the native binary receipt. Native cached and ordinary encoded streams
match one another. The native receipt is 2,878 bytes, SHA-256
`753f29553ff782d36e5402355ae062a20917d71bc250971c989ac4077e3cdcbd`;
compiler revision `d41d6e119a66983359184bdde464281da7c4debb`, standalone
fixture executable SHA-256
`6689e1b7669b2b991481bfa32dd089e333ad912cc969722037f1e28badfa15a3`.
`calcite.world.StockPeriodicDeflateTest <directory> <native-receipt>` checks
all 4,222 raw bytes against native decode, and the exact previous/current
Java zlib bytes (2,750). Native uses a different compression stream
(2,766 compressed payload bytes); cross-codec equivalence is decoded
raw bytes, **not** native encoded byte identity. The Java test without
arguments also checks 30 inputs from 0 to 900,000 bytes, exact size cap,
one-byte-short refusal, reset after refusal, immutable earlier output
arrays and use-after-close refusal.

## Scoped encoder A/B, not whole-server or whole-writer timing

`StockPeriodicDeflateTest --bench <directory>` performs alternating
A/B/B/A/A/B/B/A with the same captured 12 small bodies repeated to make
128-row groups, 128 groups per sample, in three fresh Java 21 JVMs on
CPU 7. Old bounded stream creation (A) and the new per-cut session (B)
return identical encoded bytes. Times include all row result arrays.
Thread CPU and allocations are recorded separately from wall time.

| Fork | wall A/B (ms) | thread CPU A/B (ms) |
| --- | --- | --- |
| 1 | 331.519 / 292.471 | 256.863 / 214.631 |
| 2 | 218.769 / 214.238 | 209.611 / 183.995 |
| 3 | 209.832 / 205.226 | 203.298 / 187.123 |

Median of fork medians: 218.769→214.238ms wall (-2.07%) and
209.611→187.123ms CPU (-10.73%). Java allocation per sample falls
21,346,304→4,144,128 bytes (-80.59%). Large synthetic compressible and
incompressible stress bodies (not captured terrain; ten rows, four
rounds) show mixed wall/CPU, not a universal speedup: wall fork medians
243.486→284.400, 199.022→178.890, 174.169→176.058ms; CPU
202.140→250.876, 188.980→177.683, 173.127→173.283ms. Stress allocations
19,733,408→14,748,128 bytes (-25.26%). The actual admitted scoped worker
keeps the native per-pass reuse because the measured real fixture
medians are favorable in all three forks and bytes unchanged. This does
not claim a higher whole-server TPS, lower disk force time, or general
large-row speedup.
