# CAL-3283 / D2686 — local bundle pack metadata inspection

Native #1833 ae6286e2e18f87fe9b38a356cc259587617c67aa, upstream 0a957126. D2686 adds exact root pack.mcmeta to local bundles and the plugin directory's upload contract. Native bundle.calx entry_max, PACK_META, Artifact.pack_meta and Artifact.data_hash define local bounds (1 MiB like plugin.toml; ordinary 128 MiB entries), classification and fingerprint. Artifact.data_hash includes sorted rows name + NUL + unsigned decimal CRC32 + NUL + decimal size, LF joined; it is empty when no data/ file exists. Native directory upload separately increases 4096 to 8192 files, applies 16 KiB cap and validates pack JSON; local packaging stays 65534 files.

Java already has an explicit read-only LegacyBundle inspector and CalciteV1ResourcePreview header inspector, not a bundle runtime/import/store upload owner. Before, both treated root pack.mcmeta as ordinary entry, and the archive inspector did not classify or include it in a data-entry fingerprint. Patch preserves older inspection constructor and existing path, CRC, manifest, total/entry-count limits. The exact file pack.mcmeta is classified with its own flag and local ceiling; data/pack.mcmeta remains an ordinary data entry. SHA-256 fingerprint uses exactly native metadata rows for root pack.mcmeta and all actual data/ entries. This is a metadata signature, not authentication or a new reload owner. Both existing readers' local size cap uses the same function.

Actual ZIP fixtures at 1,048,576 and 1,048,577 bytes: exact root accepted at boundary, refused beyond it; nested data/pack.mcmeta with 1,048,577 bytes remains accepted. Root metadata-only changes below_world=false to true (same 1 MiB length) change native-format fingerprint. Independent Python CRC32 and SHA256 reference:
- data/foo/function/test.mcfunction CRC32 3171453646, length 9
- false root CRC32 1227064221, length 1048576 -> ff4821c9bbd6f2d1b4bf556ab8b8b51380db2be3af60d0de7cea92fbefa15548
- true root CRC32 477339204, length 1048576 -> 8d14cd34707f0369c985d03d13d9ed5cdb2d7d367417909a1570abdaddabf21d
Both fingerprints checked against actual ZIP inspector. No data file -> empty data hash. Existing archive traversal, reserved path, case ambiguity, invalid native path, UTF8 and digest checks pass. Existing resource header/ref size/path checks pass. Baseline accepted oversized physical ZIP and missed root cap in header preview; candidate rejects both. Two suites pass, plus separate real boundary witness.

No directory upload implementation, 8192-directory limit, 16KiB store-only metadata cap, plugin bundle extraction, dynamic pack priority installation or reload are claimed. Local ZIP cap remains 65,534; independent detached preview's 4,096-header safety bound is not the absent directory upload protocol and does not change. No performance claims.

## Related source-first audits (no patch)
- #1769 CAL-2890 D2648: provider-world half-made chunk IO forwards to journal saver, batches, retains pending snapshots, respects later finished writes, separate refused capacity (128 MiB). Java ordinary Anvil live and replay explicitly gate StorageProviderPin.requireAnvil. No real dynamic provider save path or half-made provider owner. Existing Anvil late proto logic is distinct. No fake provider API.
- #1749 CAL-3075 1fb0d499: native replay records locate results and separate starts-read completion ticks, including out-of-order and abandoned requests. Java has ReplayInputTape but no production /locate search/command owner. No fabricated records.
- #1829 CAL-3242 df40030e: native flat quick-swept movement records vanilla's exact four-entry dynamic read/ticket-cache sequence. Java LiveMovementGeometry reads block cells normally against resident owner; absent cells are impassable. It lacks the new native fast-flat collision/read-air route and side-effecting four-entry chunk request cache; no isolated fake ordering helper.
- #1748 CAL-3049 D2647: native two-step full-save base, async files while journal accepts subsequent frames, retained level identity. Java StockClockSave and StockWorldRescue synchronized save owners and explicit clean-stop checkpoint verification; no native async full-save/two-base owner. No unsafe attempt to let journal prune between writes.

## actual local bundle writer

The explicit Java CLI `--pack-plugin LOCAL_FOLDER NEW_LOCAL_CALCITE_BUNDLE`
now writes the local plugin bundle corresponding to the native packer
(`src/plugin/pack.calx`, `src/plugin/directory_inspect.calx`).
It takes only exact root plugin.toml, plugin.wasm, pack.mcmeta and the
native/, src/, data/ and assets/ trees, omitting dot-prefixed descendants
and unrelated root entries. Directory entries aren't emitted. Portable
ASCII names and case/folder collisions are validated before output.
Native libraries must be directly under native/ with the native allowed
suffixes. No source symlink or other special entry is followed.

Each file uses native canonical ZIP32 metadata: little-endian local and
central records and end record, flags 0x0800, version 20, made-by 0x0314,
DOS date 33/time 0, Unix regular 0644 attributes, no extra/data descriptor/
comment and exact contiguous offsets. The JDK raw deflater is chosen only
when the result is smaller; otherwise a bounded second read of the same
open source is compared by SHA-256 and stored. Data is streamed in 64KiB
pieces, and CRC, count, same file/size/time and final limits are checked.
The output is forced and published as an explicit new same-parent file
without replacing a preexisting/racing file. This no-overwrite policy is
intentionally more conservative than native pack_plugin's replacement.
The local packer does not parse arbitrary TOML; it requires a first plain
literal top-level id and refuses the two native reserved namespaces.
It does not assert directory manifest or pack JSON validity.

Local limits: 65,534 regular files, 512 MiB total raw and output ZIP,
128 MiB normal file, 1 MiB each plugin.toml and pack.mcmeta. Directory
warnings are separate (native order: entries >8,192, ZIP >128 MiB,
raw >128 MiB, plugin.toml >16 KiB, pack.mcmeta >16 KiB); a valid local
bundle is not refused solely for exceeding a directory warning.

`LocalPluginBundleBuilderTest` verifies exact source-transcribed canonical
ZIP headers, sorted names, contiguous record offsets, CRC/sizes and strict
raw-deflate termination, actual existing LegacyBundle manifest/data hash,
same Java archive bytes independently across timestamp changes, and new
output/concurrent one-winner/refusal controls. Actual 8,192 / 8,193 and
65,534 / 65,535 file boundaries, 16 KiB / +1 manifest/pack metadata,
sparse 512 MiB raw contents / +1 and per-file cap are checked under
-Xmx150m, with all streamed sparse bytes independently verified. This
is source-derived header/canonical-content proof, not a current native
compiler/compressor byte-for-byte archive benchmark.

No plugin execution/installation, directory upload/store/authentication,
network, or automatic publication through the resource-pack host is
introduced. Native #1833 remains partial because its directory service
and inspection/admission (including parsed pack metadata) are absent.

## local directory structural preflight

`--inspect-plugin-upload LOCAL_CALCITE` is an explicit read-only local
artifact check implementing the first archive inspection stages of native
`plugin/directory_inspect.calx` `inspect_upload`, `layout` and `contents`.
Before inflating any payload it enforces 128 MiB packed and aggregate raw,
the 8,192 entry and 2 MiB central directory limits, native local per-entry
limits and the 16 KiB plugin.toml limit. The 16 KiB pack.mcmeta threshold
is a native reported problem rather than a local metadata refusal;
metadata larger than the local 1 MiB entry cap still fails.

It checks the exact canonical end, local and central header fields and
matching offsets; no gaps, overlaps, extra attributes/comments/descriptors,
folder records, unsupported methods or nonportable path names. It accepts
contiguous valid record order even if not sorted, as the native layout
inspector does (the producer sorts). Every file's actual bytes are checked
with streaming CRC32, exact uncompressed length, correct raw deflate
termination and no trailing compressed bytes, at most 64KiB buffers.
SHA-256 covers the physically checked archive bytes in order on the
same held file; header/central/end rereads and immutable attributes
guard changes. No files are extracted. The existing strict Calcite-style
JSON reader checks the small pack metadata object shape; oversized or
bad-shaped metadata and non-bundle part names are reported as problems
with a 100-message cap, and the complete contents still receive checksum
validation.

`LocalDirectoryBundlePreflightTest`: real local canonical packer outputs
and SHA match, exact metadata/header/offset gates, malformed/truncated/
under/overflow/trailing/CRC and unsafe name refusals, actual 8192/8193 file
boundary, sparse exact 128 MiB raw/+1 and oversized packed before read,
2 MiB central and 16 KiB manifest caps, pack metadata problems still read
and validate CRC, problem cap 100/+4. These execute under -Xmx150m.
CLI success means structural bytes only; no full native TOML parser,
semver/directory listing/import/build audit, account/store/authentication
or actual upload is performed. Native #1833 remains partial; this is a
local prerequisite to #1794, not a directory HTTP header or admission
owner.
