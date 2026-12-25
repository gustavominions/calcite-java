# Drained ordinary rescue journal image guard

Source context: native #1845 / CAL-3250, commit 013dcd48, D2682, and
#1761 / CAL-3141, D2659 (native revision 0a957126). The journal
must not be removed before the relevant save bytes have reached disk.
Java does not implement native hot-process adoption, separate region-worker
exit acknowledgments, or its complete panic keeper. The existing ordinary
owner closes its per-operation region files; PreparedCohortService closes
the ticketed owner and drains players before checking journaled targets
and pruning. This patch narrows that existing barrier, not a hot restart
implementation.

Previously the active checkpoint image only had to have the expected
name and extent; valid old bytes of the same extent could agree with
equally old visible Anvil bytes, despite the live journal owner's having
recorded something newer. The barrier would force the matching old image
and retire the journal. The guard now checks the active file identity
where provided, exact header bytes, complete valid contiguous frame
sequence, and replay-selected record keys, ticks, lengths and CRC32C
against the active owner's existing metadata. File records use latest
occurrence; spatial records use the unsigned saved-tick order of replay.
Unexpected or missing keys refuse. Original bounded checkpoint budget
and actual target validation/force remain unchanged. Before pruning, it
checks that the sole active journal still has precisely the captured
bytes after the target force phase. No automatic rewrite, deletion or
recovery is triggered on an image mismatch.

Actual JDK21 assertion-enabled regression, Linux, disposable physical
ordinary Anvil save: two successful saves keep distinct genuine terrain
LastUpdate values with equal deflate lengths, and force journal
compaction from journal-2.bin to journal-3.bin. Both whole journal images
and physical region images are captured. Restoring the old journal and
old region to model stale visible durable bytes caused the original
barrier to *retire* the journal incorrectly. Patched checkpoint refuses
both the old entire valid file and the old valid frame body below the
current header, preserving the test's stale journal and region bytes.
Restoring the newer captured bytes permits the usual retirement; exact
saved terrain and adjacent chunk survive the real cold owner reopen.

This is an image-validation test, not an experiment inducing actual disk
failure or power loss. If the newest bytes are really gone from both
places, the guard does not reconstruct them. It refuses an incorrect
success and preserves the remaining data for diagnosis/recovery.
CRC32C witnesses are the owner's existing accidental-error checks,
not authentication. The exclusive lease/one-writer assumption remains;
no generalized hostile concurrent writer protection is claimed. Native
#1763 panic-hook dynamic flusher replacement and named-function
quarantine, #1786 provider compressed overflow retry, and #1845 hot
adoption are still absent Java owner capabilities.
