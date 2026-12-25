# Failed journal writer is a failed ordinary save owner

Native source context: D2576 / #1745 (CAL-2891), D2659 / #1761
(CAL-3141), D2665 / #1779 (CAL-2864), #1813 (CAL-3236), D2680
/ #1815 (CAL-3207), all reviewed at 0a957126. Java has no hot restart
process handoff or provider save-service retry queue.

The Java rotation owner already treats a failed batch append or uncertain
rotation as permanently failed. A definitely refused optional compaction
open may instead be deferred when its original active image remains
valid, as in the existing CAL-2891 slice. Until now, the failed rotation
boolean was local to the writer. Some actual save callers publish to the
journal before setting their physical Anvil write-start flag. If the
journal had appended the pending record but could not complete its
rotation, those callers failed without setting the SaveWriteUncertain
physical-publication marker. The save owner then continued admitting
ordinary storage/terrain reads and could report clean close. Its journal
could already contain a newer pending write than those reads saw.

Preserve the existing writer-failed boundary, carrying its cause rather
than only a boolean. The owning SavedWorldStart's existing
requireUnfencedSave guard, command-storage admission, nonblocking
frontier check and close now also observe that volatile failure. The
world-owner fence neither introduces a new lock order nor retries an
uncertain append. Original partial physical-save marker and error
priority remain unchanged. Definite optional compaction deferral,
preflight failures, unrelated per-player preflight/progress isolation,
and clean checkpoints retain their existing behavior. This affects
admission through the actual saved-world owner; detached storage
objects by themselves do not become a new global transaction service.

Actual regression JDK21 Linux uid1000: exclusive stock owner, legitimate
terrain replacement, journal rotation threshold one byte. A disposable
journal directory retains create/search but not read permission. Its
already-open journal append and force complete; real directory traversal
for compaction receives AccessDeniedException. No replacement journal
or physical terrain write follows. The journal holds exactly the new
terrain and the MCA/neighbor still hold their old bytes. Permission
restored, original behavior still admitted a terrain read, new command
storage owner and a clean close. Patched behavior refuses all three and
a clean-rescue checkpoint. It preserves the original pending journal and
physical terrain. A new real cold owner replays the complete pending
record, restores every expected terrain byte, and leaves the neighbor
exact. Non-POSIX or privileged inability to inject the directory-list
refusal is explicitly skipped. No actual power outage or simulated
kernel force failure claimed.

Related source audit: CAL-3236 changes the native disk-loss fixture to
wait for the first asynchronous saver answers before introducing a
fault. Java's ordinary path is synchronous and this regression starts
the refusal only after startup completes, then proves exact journal and
MCA state before restoring permissions. CAL-3176 / #1757 concerns a
native journal entity-sharing test's completion timing: 40 groups over
five-tick intervals of stationary resident entities plus corresponding
same-tick terrain/player snapshots. Java has only ordinary dirty-column
entity flush at actual save/eviction/close and independent paused
checkpoint; no native journal-only shared-cadence owner. Entity-only
periodic writes cannot safely substitute for coordinated terrain/player
transfer snapshots. No native sharing or asynchronous saver completion
claim.
