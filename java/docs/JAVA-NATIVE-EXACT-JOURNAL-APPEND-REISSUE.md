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
metadata force succeeds. A streamed retained/compaction
writer has no reissue proof; its existing fence remains.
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
