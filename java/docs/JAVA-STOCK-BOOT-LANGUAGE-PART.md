# native stock boot LANGUAGE part (CAL-1819 / #1766)

Source `0a957126`, `server/boot.calx::Part.take` / `encode`, LANGUAGE,
and `chat/language.calx::Language.to_bytes/from_bytes`.
Native keeps the language part as two length-prefixed byte arrays:
little-endian u32 ends alternating key and text, and their unsigned
UTF-8 key-ordered concatenated bytes. The previous Java detached packed
language experiment proved the representation but did not implement
its real boot-file read/write path. The actual stock environment still
inflated, decoded, and normalized both language JSON documents on
every language-enabled boot.

The existing fixed physical `StockBootFiles` cache now keeps a local
sidecar for exactly that native language part. Only a held boot with
the already verified local disk archive can read/write this fixed file.
Detached/explicit indexed readers, disabled language, an obstructed
memory-only boot and the detached packed candidate retain their
previous paths. No new archive acquisition, external fetch, path
selection from cache bytes, executable admission, registry, plugin or
client authority is introduced.

The sidecar is not a full native boot.bin file. Its 48-byte Java-local
envelope carries a fixed magic/version, a SHA-256 key of the actual
language normalization/codec classes, native body length and CRC-32.
The body is the **exact native** 512,316-byte LANGUAGE payload. A
valid CRC or local header is insufficient to authorize it: its complete
body must match the independently pinned native SHA-256. The contents,
counts, ordered ends and final span are checked before producing the
same immutable MapN representation as a source JSON read. Runtime
lookup is not replaced by the slower packed candidate. Different
codec builds, truncated/longer/changed parts and missing files fall
back to the already authenticated original JSONs; the newly derived
part must equal the native pin before optional atomic publication.
The previous no-follow regular-file/parent checks and checked local
cache write are used unchanged.

## Native and physical evidence

`stock_boot_language_part_fixture.calx` reads the actual pinned local
official archive through `pack.vanilla.vanilla_language` and uses the
native `Language.to_bytes` and the exact native `Writer.byte_array`
sequence. The native fixture records:

- 66,248 bytes of offsets, 446,062 text bytes, 8,281 key/value pairs
- 512,316 bytes for both native length-prefixed arrays
- SHA-256 `eb1abfdcbcf65684952576ba1f921b460aeac6a3b303793a2e48ac631abba893`
- CRC-32 2,635,486,959

No stock translations are stored in this repository; the fixture stores
only the lengths, hash and checksum. Rebuild from the pinned Calx source:

```sh
calx build --release src/stock_boot_language_part_fixture.calx -o /tmp/stock-boot-language-part
/tmp/stock-boot-language-part /path/to/server-26.4.1.jar > stock-boot-language-part-native.tsv
```

The actual `EnvironmentOracle.open(heldBoot,true)` physical cold path
creates the sidecar, the warm path with the original outer path missing
keeps it byte-for-byte without a rewrite, and all 8,281 rows match the
ordinary detached reference. Six changed/truncated/stale/longer local
copies and a missing part are rejected and restored from authenticated
raw source; an already-held language remains identical throughout.
A directory and a local fixture symlink cannot be replaced/followed,
disabled language writes no part, and the obstructed memory-only boot
remains unchanged. All ordinary MapN immutability/fallback controls
and the existing 14 native translation JSON/plain/NBT rows pass.
The existing serial/cold/warm actual factory witness continues to
compare all nine catalog owners (9,585,640 value/rule/raw-byte checks)
and the prior ordered failure/join controls.

## Warm part read timing (separate scope from terrain/runtime)

Exact local pinned archive and warm physical cache, JDK 21.0.13.1,
fresh JVMs A/B/B/A/A/B. Both timed regions begin after the same
verified inner archive/places acquisition and pinned registry read.
The baseline is the same integrated stock catalog owner without the
language sidecar read. All twelve checksums are the same 8,281 rows,
SHA-256 `f3954764a5cf59f349ce9739b2c0b7775d22ecf2368d7bd242b031191560a0fc`.

Actual warm `EnvironmentOracle.open(boot,true)`, affinity 7,
one active JVM CPU, 450 MiB fixed heap, SerialGC:

| | baseline | native part cache |
|---|---:|---:|
| fresh JVM 1 | 587.886 ms | 144.915 ms |
| fresh JVM 2 | 392.579 ms | 175.466 ms |
| fresh JVM 3 | 887.244 ms | 167.989 ms |
| median | 587.886 ms | 167.989 ms |

The measured warm environment load is 3.50x faster (71.42% lower median);
these measured ranges do not overlap. It is not a steady-state text
lookup benchmark.

Actual full warm `OnlineWorldFactory` with the existing two eligible
boot workers, affinity 6,7, two active JVM CPUs, 650 MiB fixed heap,
SerialGC, both with language requested:

| | baseline | native part cache |
|---|---:|---:|
| fresh JVM 1 | 3545.037 ms | 5156.551 ms |
| fresh JVM 2 | 6939.881 ms | 5120.082 ms |
| fresh JVM 3 | 6275.305 ms | 3471.909 ms |
| median | 6275.305 ms | 5120.082 ms |

Observed median difference -1155.223 ms (-18.41%, 1.226x), but the
ranges overlap substantially on the busy attached machine. Do not
attribute the entire full-factory difference to this one part or claim
a full boot speedup established by those noisy results. This is the
genuine physical LANGUAGE part port; the other four native boot.bin
parts, complete native key/fingerprint/boot.bin envelope and their
cache semantics remain distinct, unimplemented work.
