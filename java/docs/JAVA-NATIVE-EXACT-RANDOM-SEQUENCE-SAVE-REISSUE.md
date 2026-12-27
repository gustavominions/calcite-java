# exact ordinary random sequence file save reissue

Native #1745 / D2576 (`ba23570f` in upstream `0a957126`)
rewrites a refused saved file in full even if the rescue
journal already has its bytes. This bounded Java slice is
the existing canonical `data/minecraft/random_sequences.dat`
file of the stock saved-world RandomSequences owner, with
an actual owned ordinary rescue journal and exclusive world
lease. No new file, arbitrary path, guest, provider, random
sequence creation or command authority. Unjournaled, missing,
noncanonical and unproved-identity histories keep their
previous saved-data publication. The current strict native
stock RNG envelope/state validator is used for both existing
and intended GZIP bodies without drawing or reseeding.

The original captured raw bytes, target identity and exact
world/data/minecraft parent identities are required. The
full staged encoded file is written and forced normally.
The stock journal reads those exact staged bytes, checks the
canonical shape and forces a fresh single record (no
checksum-only duplicate suppression). No live saved image or
RNG dirty receipt changes before real target publication.

On one recognized transient refusal with the original target,
held lease, parent identities and complete first staged image
proven unchanged, create a fresh owned temporary, write all
of the same intended bytes, force it, prove both original
and new staged images, and atomically replace the same
known target followed by its existing directory sync.
Verify the exact moved identity and raw body before returning
the successful receipt. Do not append a second journal record
or consume RNG again. Unknown/permanent/refused proof and
second failure fence the existing owner. An uncertain move whose target or temporary is changed is
not retried; no guessed repair after a partial publication.
A substituted foreign temporary name is not deleted. The
separate known-completed-move directory refusal below
requires stronger proof; no generic pending file queue,
backoff or move/force-only retry.

`StockRandomSequenceExactSaveReissueTest` uses the real
stock sequence saver with existing current RNG state. Two
controlled failures at the fully staged and journaled
before-move boundary (resource temporarily unavailable and
disk-full reason) then succeed by full same-byte restage.
JFR observes two separate complete physical temp writes,
exactly one real metadata force for each and just one
metadata force on the actual journal. The original target
and exact durable journal are preserved until the final
publication; live RNG state/dirty bit demonstrate no second
draw or early receipt. An independent subsequent real
command storage save proves the stock owner stays healthy;
cold startup restores an explicitly removed latest RNG file,
then clean checkpoint preserves exact raw bytes and state.

Eight controlled refusals: permanent error, second transient
error, changed/missing/replaced target, changed/missing/
replaced staged image. Same-sized original-byte path
replacement is refused by identity. A foreign replacement
at the temporary name remains intact. The source journal
stays exact, no later healthy save/retirement/close. Where
actual POSIX directory permission denial is supported, an
actual refused atomic rename after the durable record
produces no target publication or retry. New-target and
unjournaled ordinary controls continue unchanged. The two
controlled transient cases do not simulate a complete OS
hardware disk-full or power-loss condition. Native wider
independent pending file ownership/retry, deferred coalesced
later journal batches, stop marks and plugin providers remain
outside; #1745 remains partial.

## exact completed move followed by refused directory sync

D2576 also says to write the file again in full even if it
already reads correctly. The ordinary canonical RNG owner
now distinguishes a successfully returned atomic move from
a move of unknown outcome, and the actual next directory
sync boundary from other post-move reads. Before entering
the directory sync, prove the first temporary name is gone,
its inode is exactly the current canonical target, the raw
intended bytes match and the original lease and directory
identities remain. Only a recognized transient refusal at
that precise directory-fence boundary admits one reissue.
The old first temporary must stay gone; the currently
visible exact moved inode/bytes become the new before-image.
Restage the entire intended file, force the new temporary,
prove the exact existing moved target, atomically replace it
again and force its directory before the successful receipt.
No second journal record, additional RNG draw or force-only
retry; do not treat errors after a successful directory sync
as retryable sync failures. Uncertain move return (even if
file bytes appear correct), changed/missing/replaced target,
reappeared temporary name, permanent or second failure fence.
An already moved temporary name is never cleaned up if it
reappears, even with the old inode.

`StockRandomSequenceMovedSyncReissueTest`: two controlled
transient reasons after the first actual verified move,
before its directory force. Both trace the existing owner
through actual MOVE1/SYNC1/MOVE2/SYNC2 boundaries, two
physical full temp writes and metadata forces (JFR),
exact distinct staged/moved file identities, the single
actual durable journal force/frame, final actual directory
force on POSIX, unchanged dirty RNG before final receipt,
later actual command save and cold restoration of removed
RNG target. Seven refusal controls: permanent sync, second
refusal, changed/removed/replaced moved target, reappeared
former temp, and actual move performed at the before-move
fixture boundary without successful owner return. The last
case has the intended visible bytes but must not merely
guess a completed move. Where available, actual POSIX
directory open refusal after a real successful move retains
the exact moved target/journal and fences, no second attempt
(as its AccessDenied reason is not the bounded transient
classification). Controlled transient injections do not
claim OS disk-full/power-loss validation.
