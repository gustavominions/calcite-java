# exact ordinary failed journal append reissue

Native #1745 / D2576 (`ba23570f` in upstream `0a957126`):
what failed is written again in full on the same journal
file over the failed frame, not merely synced again. The
source also retains failed/later batches, coalesces by key,
backs off 1,2,4,8,16,30 seconds, continues independent
file/region work, supports provider stores and marks failed
stops. This patch ports only the exact bounded immediate
ordinary live saver reissue, not those other behaviors.

The actual ordinary `journal` rotation owner invokes it
only with no pending base publication. The existing new
owned file is opened once, with the readable descriptor
needed for proof. An incremental SHA-256 covers the
complete header and every committed encoded frame. Previous
sequence and committed offset advance only after a real
metadata force succeeds. A streamed held-base or other unproved compaction
writer has no reissue proof; its existing fence remains.
A successfully published exact ordinary successor can
transfer the proof under the additional rules below.
Low-level nonrecoverable `append` retains its original
failure fence.

On one recognized transient disk refusal and only when the
original descriptor is still open and the committed extent
is known, verify its owned regular path identity, length,
complete prior committed bytes and exact physical partial
(or complete) suffix of the intended frame. Verify stable
physical extent/mtime/identity during the proof. Reposition
that same descriptor to the original offset, overwrite the
whole original frame, perform a real force(true), then
verify exact completed suffix and unchanged committed
prefix before sequence/receipt publication. No truncation,
new file, guessed offset, force-only retry, or third
attempt. Refused proof, changed prefix/suffix/identity,
unknown error, closed/interrupted descriptor, repeated
refusal and post-force proof failure keep the owner fenced;
no subsequent target publication or journal retirement.
The ordinary proof's running hash does not re-read the
entire journal on a successful normal append. Full physical
prefix verification is performed only on a reissue.

`RescueJournalExactAppendReissueTest` uses the actual
lease-bound ordinary command storage and `journal-1.bin`.
Two cases install a controlled transient refusal after a
real 37-byte frame prefix and after a real complete frame
before force. Both observe exact prior raw journal + target,
same held descriptor, byte-exact frame and original offset
on every attempt. JDK21 JFR observes the physical journal
writes: full frame +37 bytes or twice the full frame, one
real metadata force in each. Both successful saves continue
to a later real save and a cold owner read. Each journal
contains exactly three sequential one-record frames with
raw target bytes matching the last frame. Unrelated Anvil
bytes remain unchanged.

Seven controlled negative modes cover permanent refusal,
repeated transient refusal, changed previous committed byte,
changed partial suffix, truncated previous extent, actual
closed descriptor and actual same-sized path replacement.
They retain the failed raw input, refuse subsequent saves
and retirement, and do not report healthy close. The
fixtures inject an IOException at a precise real-write
boundary; they are not actual hardware disk-full or power
loss tests. The policy is deliberately narrower than native
D2576's complete live backlog/retry/late-stop and provider
architecture; the revision remains partial.

## verified optional ordinary compaction successor

The same exact reissue is available after an ordinary
optional compaction only when its prior active owner has a
complete committed source hash. The bounded source scanner
computes that entire SHA-256 while validating the existing
frame checksums, including obsolete records; it also binds
each selected retained row's exact encoding by SHA-256.
Copying verifies the source row SHA and previous checksum
before a replacement frame completes. The replacement
retains just its expected final frame header and the SHA of
its actual copied body, not the body itself. After every
frame's actual force and the successor's directory sync,
but before swapping active writer or retiring any prior
file, the same replacement FileChannel checks the exact
header, frame headers, every retained body SHA, complete
extent and stable file identity. A bounded 64KiB buffer
builds the successor's committed chain. Held-base, ambiguous,
nonordinary and unproved source histories keep their prior
fences. No early receipt or change to compaction deferral.

`RescueCompactedExactAppendReissueTest`: two actual ordinary
command namespaces saved under the same world owner until
a real optional rotation retires journal-1 and publishes
journal-2. Its forced source witness checks both retained
raw payloads against the original active journal. Partial
and full controlled first refusal then perform exact full
reissue over the new descriptor, with exact journal bytes
and three sequences (compacted batch, reissue, later save),
JFR observes one real metadata force and all intended
physical bytes, and cold replay restores the explicitly
removed latest target. Three physical same-size CRC-valid
corruption controls: obsolete committed source row, forced
but not yet published replacement row, and active compacted
committed prefix. Each refuses before the next target or
source retirement and preserves its raw input; no healthy
later save/close. These tests inject controlled file changes
and IOException boundaries, not hardware failure.
