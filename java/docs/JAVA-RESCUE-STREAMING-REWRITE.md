# Incremental retained-record rewrite in the ordinary stock journal owner

Source: upstream #1809 (CAL-3206), merge
`9d3cd3e388b659b4f1f58d5b075208b5384498f3`, current
`src/storage/rescue.calx::Rewrite` and `copy_last`.

On top of the preceding Java #1745 optional-create-refusal and #1755
8 MiB rewrite-piece changes, the ordinary format-2 owner no longer
materializes the retained record payload map or entire source frames.
A buffered 64 KiB cursor checks the exact active header it wrote, every
frame's declared extent, record count, fixed fields, UTF-8 key and CRC-32C,
and the existing latest metadata (kind, tick, payload length/checksum).
For only retained records it stores source offsets, lengths and checksums,
and constructs the same pieces in the previous Java first-insertion
key order. No retained payload is allocated for this index. Reading is
limited to the exact owner extent. If the source size, regular-file
identity (where a file key is available), extent or pathname has changed,
the rewrite refuses rather than continuing with the wrong file.

The compacted writer uses the same new-file owner and create/refusal gate.
It streams the raw retained record headers, keys and payloads in 64 KiB
pieces directly from the original journal, verifying each raw-record
checksum again as it copies. Frame CRC is computed on those bytes. Even
a singleton bigger than 8 MiB is copied in bounded pieces. The destination
frame length starts at zero, so it cannot be accepted before source
verification completes; the writer patches the checksum and then the
length, forces the frame, and advances the actual append sequence and
position. The ordinary un-compacted append method is unchanged. The
reader is closed before publication/sweep, and the existing destination
extent check, directory sync, owner swap and oldest-first retirement
remain in place. No old log is removed on a failed copied frame, and
the uncertain new writer is fenced. The already-verified format-2
recovery can read the original journal plus any complete replacement
prefix. Concurrent, non-cooperative edits to the world files remain
outside the ordinary owner's contract.

Validation (Linux, JDK 21, assertions enabled):
- Byte-for-byte equality to the previous materializing #1755 encoder
  with a 10 MiB source frame, 9 MiB singleton, empty and updated records,
  first-insertion order, dropped nonspatial record, unsigned max batch
  tick, generation pruning, changed owner headers and the next append
  after rewriting. Frame boundaries, sequence numbers, CRC and exact
  checkpoint extents are included in the comparison.
- CRC-valid changed retained material, malformed CRC-valid record count
  and corruption in an otherwise dropped record all refuse before a new
  file is made. A source byte changed after offset indexing fences the
  uncertain replacement; its frame length remains zero even after copying
  raw content. The old file is left untouched by compaction. POSIX
  missing/changed active-file name/identity fixtures also refuse and
  retain the original before-image.
- In a fresh child JVM with `-Xmx32m` (reported maximum heap 32,440,320
  bytes), the actual ordinary owner appends 48 valid 900,000-byte NBT
  terrain arrays to a 43,208,743-byte journal. The previous #1755 path
  fails with OutOfMemoryError in `readRetained` and leaves the original
  journal. The streaming owner finishes the same rewrite to 43,207,567
  bytes. A separate verifier checks all 48 raw journal records, keys,
  ticks, complete frame checksums and the per-frame bound. This is
  bounded-Java-heap feasibility, not peak process RSS or a measured
  latency improvement.
- The #1755 stock actual interrupted-prefix and complete replay test and
  #1745 create-refusal/continued-save/fence test still pass, as do the
  existing rotation/retirement/marked recovery and oversized terrain
  recovery suites.

This implements incremental ordinary retained-record I/O, not the entire
native provider/shared journal rewrite mechanism. The Java order remains
the previously supported ordinary key order, not the newer native
physical-offset sort. The owner preserves its existing visible replacement
plus original journal protocol, per-frame forces and exact crash-prefix
recovery, rather than implementing the native temporary-file publish and
single end sync. The input scanner is deliberately strict on all source
frames (including discarded records), and the full startup recovery
path is still bounded whole-file reading as before. No claim of native
Windows fault coverage, whole-server speed, provider protocol parity or
safe simultaneous external modification.
