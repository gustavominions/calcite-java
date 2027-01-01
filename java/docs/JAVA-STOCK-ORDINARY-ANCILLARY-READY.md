# ordinary healthy two- or three-file saved-data ready cut

Native `Saving.hold/release` hands complete typed `Save.Data` images to
the journal before its independent file writers run (#1748, CAL-3049).
The Java ordinary journaled periodic path already owned scheduled events,
random sequences and stopwatches, including their exact file-reissue and
backoff machinery. It previously appended each complete healthy image
separately.

The actual OnlineWorldFactory ordinary periodic checkpoint can now take
the complete selected set of two or three existing canonical changed
files as one ready cut under the
already enabled local journal and sync-chunk-writes=false policy. It
retains the existing Java schedule → RNG → stopwatch owner order. The
named journal must be current, with no pending file or held unnamed
metadata base, managed/provider owner, overlapping checkpoint or active
peer. The files are exactly the three preexisting typed filenames; no
new target directory, alias, extension or missing/partial/migrated input
qualifies. Each current and intended compressed image is capped at 256
KiB. The physical target must be an existing single-link regular file
with its exact current bytes and held identity. All selected candidates are
checked before any temporary is created or forced. A clean unselected
file is left untouched; a selected no-op, unsupported source, singleton
or pending generation retains the old independent scalar checkpoint.

The same exact original sources and private forced stages are checked
before a complete ordered named journal receipt, and before each
physical move. The original exact physical/reissue helper is shared
unchanged: same file and directory fences, exact pre-move/postmove
refusal classification, same full-file second attempt and typed pending
record where already supported. A confirmed transient refusal retains
only that file's existing pending handoff and monotonic clock, while
independent later files still publish. Matching current dirty cuts
alone retire; younger unhanded state remains dirty. Ambiguous journal
or physical publication retains the existing source fence. No new
replay, recovery, pending-file or general saved-file authority is added.

## actual source evidence

`StockOrdinaryAncillaryReadyTest` drives two actual local existing
ordinary owner cuts: scheduled function and tag, live stock RNG, and
stopwatches. Default and selected physical compressed files match
byte-for-byte before/after, and in the healthy cold owner. The test
checks the entire actual typed durable frame before the first file
moves, each actual staged file's exact bytes and independent ordered
target receipts. JDK 21 JFR on the existing journal file:

| two ready cuts | default scalar | selected |
|---|---:|---:|
| exact typed records | 6 | 6 |
| journal metadata forces | 6 | 2 |

The 66.67% reduction is journal-file force count for this fixed family
only, not target-file durability or server throughput. The same test
drives an actual grouped schedule transient refusal at the original
two reissue attempts, independent RNG/stopwatch acceptance, an exact
one-second retry deadline, unhanded younger dirty state and an ordinary
scalar successor. An unchanged third file selects the previous scalar
route without any extra staged or journal force. The real
OnlineWorldFactory periodic autosave selects the full ready cut and
cold reads its exact files.

Each of the three possible two-file selections now has two actual
successive physical/cold captures. The unchanged omitted file retains
its complete compressed bytes, inode and mtime. Each ordered pair has
identical compressed physical results versus scalar writes and 4 → 2
actual journal-file forces (50% reduction). The middle-file omitted
case also refuses the second selected target after the earlier selected
target is durable, keeps the exact typed pending stopwatch for the
existing monotonic one-second reissue, retains the younger unhanded
watch and then accepts the next two-row cohort. The actual online
periodic owner selects schedule + random sequences with an unchanged
empty stopwatch. No new target or pending kind is introduced.

`tools/reference/ordinary_ancillary_ready_cut.calx` reconsumes the
actual Java physical before/cut/next saved files. It uses native
`Saving.start/open_journal/hold/release`, actual `Save.Data`,
`read_journal`, all three native save receipts and actual written
files, then cold read after native clean stop. The two native journal
frames have three ordered typed records each and match all 1,046
uncompressed Java raw NBT bytes. The frozen TSV records exact
per-image SHA-256. Native and Java compressed encoding is not assumed
identical. Both native reconsumptions have SHA-256
`18e9d2df9b1eb1e0fae46ceea54bdab7a397c6ea7bdbd5d5f880b36fea3befd4`.

`tools/reference/ordinary_ancillary_ready_pair.calx` independently
executes all three two-row combinations through the original Calx
`Saving.hold/release`, exact journal key order and native physical
write/clean-stop readers (0a95712650ed9, compiler ff3db0faa923).
The 12 selected native bodies, 2,082 uncompressed NBT bytes in six
complete two-record frames, match the exported actual Java cuts.
All six omitted compressed native source snapshots remain unchanged.
The Java regression reads the frozen per-body TSV; native stdout
SHA-256 is
`7c45b34577b7b9aa38eb28969e1010e11f5b3715da5995ba2da9839cad4b7f57`.

Existing scalar `StockRandomSequenceExactSaveReissueTest`,
`StockRandomSequenceMovedSyncReissueTest` and
`StockOrdinaryAncillaryPendingRetryTest` retain their original
reissue/pending/identity/online coverage. The grouped positive witness
requires the same supported single-link physical filesystem identity;
unsupported platforms keep the existing scalar policy. Native general
full-level, provider, player and cross-family saver scheduling remain
outside this healthy fixed-family source.
