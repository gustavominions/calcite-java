# Stock packed language (CAL-1819 / upstream #1766)

Source: `eaf07ad45144ce06966f3aca57189da735ee8677`,
`src/chat/language.calx::Texts` / `Language.to_bytes`. Native sorts language
keys in unsigned UTF-8 byte order and stores alternating key/value bytes
with their little-endian u32 end offsets. Lookup binary-searches key pieces.
Language normalization, dropped/renamed keys, missing-key fallback and the
ordinary text expansion path are unchanged. The authenticated `EnvironmentAssets` stock owner can explicitly construct
this immutable representation through a package-private candidate path; the
ordinary owner continues to construct MapN. Its two known read-only endpoint
consumers can retain a packed instance. Other input maps still
use the original defensive `Map.copyOf` path. There is no guest ABI, callback,
permission, archive acceptance, or boot-file write change.

`PackedStockLanguageTest` opens the real pinned 26.4.1 stock archive and
independently reconstructs the source-defined layout from the normalized
reference rows. Old MapN and packed owner have exactly 8,281 key/value pairs;
66,248 offset bytes plus 446,062 UTF-8 payload bytes. SHA-256 over the LE
offsets followed by payload is identical:
`147462f52479f810460a29837a8a0878f8279ac0a6cdd59b6eeafa061127ca75`.
All keys, absent-key fallback, 33,124 concurrent exact reads, immutable views,
copy isolation and non-ASCII/supplementary code point ordering are checked.
The UTF-8 byte ordering and surrogate controls use a small independent
constructed table; that is not an additional stock archive. The existing stock text-plain endpoint fixture runs on both candidate and
default owner, and actual text projection compares all 14 pinned JSON/plain/NBT rows.
Text syntax/surrogate/translation regressions and ordinary boot remain green. `OnlineLocalBootBundleTest` retains the one
local archive acquisition and verifies its obstruction control.

## Representation and lookup cost (separate measurement)

On the attached Linux JVM 21, CPU 8, one active processor, 350 MiB heap,
repeated independent A/B processes with 10 warmup rounds and 40 measured
rounds of all 8,281 actual keys (331,240 reads), identical observable
checksum 69,031,360:

| | MapN baseline | packed candidate |
|---|---:|---:|
| reachable owner+payload shallow bytes, identity-deduplicated | 1,299,872 | 512,488 |
| corresponding objects | 33,126 | 9 |
| median lookup wall, 5 processes each | 37.308 ms | 94.783 ms |
| thread allocation during lookup | 2,456 bytes | 21,698,776 bytes |

The owner graph size was measured via a separate Instrumentation agent over
only the known MapN data array, unique key/value Strings/backing arrays and
map object, versus packed map, backing arrays and its immutable view objects.
It excludes unrelated registry/VM memory and process RSS. The packed native
representation uses 60.58% fewer retained graph bytes, but Java must decode
and copy returned strings. The comparison thus shows a **2.54x slower**
lookup workload, not a throughput optimization. No whole-server performance
claim follows, nor should the representation be selected on a performance
branch solely for this result. The ordinary Java MapN remains the default;
the packed path is available only as an internal authenticated candidate.

The upstream five-part CRC boot cache, parallel write/read, on-disk cache
admission/invalidation and its claimed boot improvement are not implemented
here. The upstream revision remains partial.
