# Ordinary bounded journal rewrite

Native CAL-3206 / D3206
[9d3cd3e3](https://github.com/ellipog/calcite/commit/9d3cd3e3):
`Journal.copy_last` sorts the latest retained record locations by
source file and physical offset, uses the maximum retained record
tick in newly framed ordinary batches, keeps a frame within the
configured piece except for one larger record, writes beside the
destination name, and syncs the finished rewrite.

Java's existing single-source ordinary rotation now emits the latest
physical-offset order rather than first key insertion order, and
uses the latest retained record tick instead of an unrelated source
batch tick. Default framed piece remains 8 MiB, including record
headers/keys and frame overhead; a singleton larger than that is
still streamed whole. The exact existing source-CRC/frame/sequence
and owner checks remain. The current owner's complete committed SHA
is checked where available; selected rows retain their CRC and exact
encoded SHA across the actual copy. No damaged discarded-history
exception or new lost-source admission is introduced.

For the already verified ordinary committed source and real held
directory identity, stage a new sibling exclusively, stream copied
bytes through bounded read/write buffers (up to 1 MiB each), compute
the actual frame checksum, patch a larger frame only after its
selected records pass, and force the complete stage once. The old
committed extent is rechecked before the new name can exist. Publish
the final complete inode by atomic no-replace same-directory link,
then unlink only the owned staging name (same stable new-name effect
as the native rename). Reopen the same inode using its final name,
force the directory, verify the complete exact successor on that
descriptor, check the original source identity/set again and only
then retire older names in the existing order. The new descriptor
has its exact ordinary committed append chain. A definite unsupported
link operation with exact unchanged stage and still-absent final
name or an unavailable directory identity uses the prior strict
direct writer, not an unproved replacement; other failures fence.
The already separate two-source held-base union is unchanged.

Actual byte controls exercise pieces 1, 90, 700, 5000, the default
8 MiB, repeated keys, zero-length rows, a >8 MiB singleton, retained
unsigned maximum tick, omitted high-tick history, physical
source-order selection, framing, later append and generation prune.
The 43,208,743-byte ordinary journal rewrote 48 exact retained
records to 43,207,567 bytes in a real 32 MiB maximum Java heap.
Physical older/exact source, CRC-valid obsolete source, copy-change,
directory-create, ambiguous final name, staged publication and later
ordinary append controls remain fail-closed. An actual refused stage
or CRC-valid historical source drift after staged force exposes no
final file; an intervening foreign final name is not replaced.
Two actual halted JVMs leave the older journal (one after staged
force before final name and one after atomic link before staging
unlink/directory force). A separate cold ordinary owner recovers the
exact newest command-storage bytes. Existing physical Anvil retained
rewrite, torn split recovery, exact successor append/reissue and
oldest-first retirement controls also pass.

Measured JDK FileWrite/FileForce events, same actual 48 retained
records / three output frames / 19,207,490 output bytes,
SHA-256 `d33b3b2016db444a47bf4ff72bfa86ca44efa97e575da148ddcc73e4d7c9797c`:
346→24 replacement write calls (−93.06%), 4→1 metadata-inclusive
replacement data forces (−75%), exactly 19,207,514 physically
written bytes including frame field patches. The directory fence is
separate. The CPU8, same-JVM-configuration fresh-process unprofiled
A/B/B/A of this narrow required-base operation measured old wall
119.540/85.088 ms versus new 230.282/211.666 ms (median
102.314→220.974 ms); old thread CPU 72.719/49.419 ms versus new
191.412/172.186 ms (median 61.069→181.799 ms). The additional exact
committed-source and successor verification is work the old
required-base CRC path did not perform. This is a bounded-memory,
publication-safety and physical-I/O result **with a measured elapsed
and CPU regression**, not a throughput/speedup, Calx wall-time,
or server-TPS claim.

Native provider-owned/shared history, multi-source dropped-world
selection, native tolerance of damage/missing obsolete source and
failed-journal rebind are not implemented by this ordinary change.
The Java source index remains intentionally strict and validates
the held complete history rather than dropping unverified bytes.
The unsupported-link fallback is conservative; the physical link
and crash evidence here is Linux, not a new Windows or unsupported
filesystem execution. Source correspondence is to the exact native
revision and its tests, not a fresh full native server run.
