# Native immutable local asset ZIP append

Native source revision `0a957126`, `plugin/resource_assets.calx::snapshot`
and `merge`, calls the ordinary stored `std.zip.Writer.add` with
each complete immutable selected body. Its local header contains the
known CRC and it appends the bytes in native winner order. The existing
Java explicit pinned bundle capture already holds the checked raw assets
in a private immutable spool with exact sizes and CRCs; nevertheless
the shared stored ZIP writer still wrote for each entry a zero CRC,
sought backwards, patched it, then sought forwards again.

When all final selected winners have that existing immutable spool
receipt, the actual local merged-pack builder now opens its same
private staged ZIP writer in forward-only mode. It sets the known CRC
in the native header and tracks the append offset without repositioning
the physical channel. When header plus payload fits its existing
64 KiB buffer, they are appended together; larger entries retain the
same bounded stream. Every selected spool's bytes still receive the
same actual CRC check and the same before/after file identity checks.
Metadata, winner/conflict order and the central/end records remain
unchanged. A single loose winner keeps the previous backpatch path.
No changes to capture, exclusions, limits, private spool cleanup,
stage force, exact final physical SHA-1 reread, no-replace local
publication or existing held pack admission.

## Native and cold evidence

`tools/reference/immutable_bundle_asset_zip_fixture.calx` creates two
actual local stock-shaped bundles, reads them with native
`read_bundle/snapshot`, then uses native `merge`. It also uses one
ordinary real loose source for the mixed control. It contains 9,216
distinct small selected textures, reversed bundle order, duplicate
winner/model provenance, excluded page/root files, zero-length data,
both sides of the header+64 KiB threshold and a 196,731-byte stream.
Compiled with pinned Calx d41d6e11. The native witness:

| | ZIP bytes | SHA-1 | ordered conflicts |
| - | -: | - | -: |
| all immutable bundle winners | 1,782,359 | e59c722987d0f7dd22ee8880857b7bb5b136142c | 3,073 |
| with one loose winner | 1,783,242 | 43dcd66e1a1c974d89d1d76568283463c15079c8 | 3,073 |

The two-row checksum witness has SHA-256
`66f488872c25029564b61aa9fdf1c0d7b7062c44d827982ce2c2f18f4b52f4c8`.
`ImmutableBundleAssetZipTest` compares the complete 3,565,601 Java
ZIP bytes to the physical native archives, including a run using
the native-made inputs. Independent cold ZipFile reopen checks all
18,445 stored entries, lengths and CRCs, 6,146 ordered conflicts
with the native transcript hash and exact model winner. Physical
old destination and wrong pin are refused; mutating the original
caller artifacts does not change the completed ZIP bytes. The
previous `LocalSourceAssetManifestTest` and
`LocalMergedResourcePackTest` also pass their existing pure source,
page filtering, exact original native images, count and byte ceilings,
case/shape and local no-replace controls. Their optional stock
network/holder child paths were not requested in this slice.

## Scoped measured work

JDK21 on a shared VM, CPU7, one active JVM CPU, 150 MiB fixed heap,
SerialGC. Six separate JVMs A/B/B/A/A/B, each one warmup and three
measured **actual complete local merge** builds over the same pinned
native input archives; all 18 outputs have the same native SHA-1 and
SHA-256. Times exclude the separate post-return output hash check but
include the actual builder's unchanged final physical SHA-1 read:

| matched fork | baseline elapsed / thread CPU ms | candidate elapsed / thread CPU ms |
| - | -: | -: |
| 1 | 507.219 / 232.080 | 573.377 / 248.104 |
| 2 | 1182.989 / 439.767 | 679.250 / 279.316 |
| 3 | 1261.676 / 482.663 | 644.218 / 266.542 |
| median of forks | 1182.989 / 439.767 | 644.218 / 266.542 |

The observed pooled elapsed median is 1070.402→644.218 ms
(−39.82%); median of fork medians elapsed −45.54%, thread CPU −39.39%.
Two of three fork pairs favor the candidate on both measures. The
shared machine is noisy and the first pair is a regression, so the
timings alone do not establish a machine-independent speedup.

One separate real JFR run per variant records `jdk.FileWrite` with
threshold zero for the actual stage file. Its write events fall from
27,445 to 9,229 (−66.37%) and written bytes from 1,819,247 to
1,782,359. The 36,888-byte excess in the old writer is precisely
9,222 four-byte CRC rewrites. The candidate retains the final
physical hash and produces the exact same native archive. This is
an actual bounded local artifact improvement, not a whole-server
latency or throughput result, live plugin loader, hot process/socket
adoption or a full #1752 claim.
