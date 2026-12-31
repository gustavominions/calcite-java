# Ordinary pending level.dat publication

Native CAL-2891 / D2576 source revision
[ba23570f](https://github.com/ellipog/calcite/commit/ba23570f):
`server/saving.calx` retains the newest already encoded file after
the durable journal, with retry delay starting at one second and
doubling to thirty. This extends the existing ordinary fixed-file
retry to an exact level-only metadata checkpoint on the existing
serial metadata worker. It does not introduce an independent
metadata or player owner.

The existing exclusive ordinary stock owner must hold a typed current
primary and prior backup, each with a distinct single-link regular
file identity and the complete verified bytes; the same root identity
and all other metadata sources are checked. Both desired GZIP images
are staged before the durable journal. On physical publication backup
moves and fences before primary. A known transient refusal can retain
the pending pair only while primary remains the exact original image
and identity, backup either remains exactly original or is exactly the
owned staged former primary, and every surviving stage is proved.
A primary that moved even if its subsequent fence/refusal failed is
not reissued; the existing sticky uncertainty remains. Unknown source, foreign aliases, missing prior, an unnamed metadata
journal base without both exact committed source chains, managed/provider
and broader multi-file cuts do not gain retry admission.

The newest actual level-only metadata snapshot during backoff enters
the durable journal immediately after exact predecessor verification,
without moving either physical file or resetting retry time. Mere
retry ticks never capture newer unsaved live state. All physical
receipts are needed before accepting the associated clock, difficulty,
rule, weather and border snapshot. Independent command saves and
named journal compaction preserve the exact newest pending level
record; journal retirement cannot ignore it. Explicit checkpoint and
normal close drain the existing worker and require physical retry
before final metadata publication. The lease retains the journal on
refusal.

Actual physical controls use explicit transient-refusal injections at
the real `MetadataPublication` stages: moved/fenced backup with
unchanged original primary; 1/2/4/8/16/30/30 monotonic delay;
newer actual snapshot journaled during backoff; independent command
saves; twelve actual independent saves with named compaction; exact
latest primary and old-primary-as-backup after acceptance; retained
journal cold recovery before any physical retry. A same-byte foreign
primary inode refuses, and an injected post-primary-move refusal
keeps sticky failure without a second physical primary move. The
actual `OnlineWorldFactory` level-only autosave, newest capture
during backoff, independent command save and later metadata-worker
retry reproduce the exact accepted pair and cold state.
`StockLevelPendingRetryTest`, `StockMetadataCheckpointTest`, and
`OnlineMetadataLaneTest` verify the actual owners.

The fault injection is not a claimed observed kernel EAGAIN or a
fresh native server execution. This is the narrow ordinary
level-only slice compared to the exact upstream source. Native
all-file/player and failed-journal queue, broader metadata cuts,
provider state and written-past stop remain partial; no whole
CAL-2891 closure is asserted.

## Exact large-journal held base

Native [CAL-3049 / D2647 at 29b94105](https://github.com/ellipog/calcite/commit/29b94105)
also keeps the earlier named journal while an unnamed active journal
accepts records and the level target is refused. Only the same exact
ordinary level-only owner can retain this base in Java. At the actual
8 MiB boundary, capture the old descriptor's committed SHA-256 before
closing it and create the active unnamed journal with its own exact
committed chain (ordinary *non-recoverable* append while held). The two
sources must remain the exact distinct file identities, current framed
extents, headers and owner-tracked bytes. The newly handed level image
must match the existing base receipt and current generation; only
this typed newest pending level may replace its one key in the active
unnamed journal. Other generic level writes still refuse. Independent
ordinary records use the unchanged held append path. No merge or
retirement occurs before the actual primary and backup publication.

Accept latest physical pair first; only then publish the current-level
named union of every latest retained record, in ordinary order. The
successor is forced and independently verified on its actual
descriptor, both previous committed chains rechecked and the same
current level identity confirmed before retiring the two sources.
The named successor carries the actual committed-chain proof for
subsequent ordinary pending receipts. Any uncertain primary move or
union failure remains fenced, not a new retry path.

Actual test: four real >8 MiB journals grown by bounded, incompressible
ordinary command-storage writes, not padded fixtures. A pre-primary
injected refusal keeps the old named journal unchanged, the actual
unnamed journal accepts newer level and two independent file records,
and the prior physical pair remains exact. The successful path
names the exact ordered latest union only after physical
level/backup acceptance, then a later actual named refusal, newer
snapshot and retry prove the successor's committed-chain handoff and
exact cold files. A separate retained-journal close before any
successful physical retry restores the latest exact level/independent
files cold. Valid-frame same-size historical drift in either source
is independently refused by the full original SHA before any target
retry or journal retirement. The fault is injected at the real backup
stage as before, not a claimed kernel or native runtime fault.

This preserves all latest records rather than the broader native
per-full-save file-key dropping/prune and parallel multi-owner
receipt ordering. Both #1745 and #1748 remain partial as described
above; no failed-journal or provider authority is introduced.

## Named pending level with ordinary clock/rule autosave sidecars

Native D2576 writes independent file saves even where the level file
waits; D2647 permits the new pending metadata batch before physical
publication. A real ordinary named level-only pending pair used to
reject a later valid metadata snapshot just because its global clocks
or game rules also changed ("pending ordinary level requires an exact
level-only metadata cut"). Normal clock progression could therefore
turn a known recoverable level refusal into a refused autosave.

The existing ordinary metadata stage now permits **only** existing
canonical current root `world_clocks.dat` / `game_rules.dat` in that
already-owned named pending level cut. Its exact latest level and
changed sidecars enter one verified durable journal batch; the backup
is still a physical paired level source, not a journal key. The
bounded retained journal verifier checks all the latest typed rows
against the same committed physical identity. The two existing
sidecars retain their exact captured physical source and staged
file identities, original parent directory identities, validated
current typed bytes and ordinary saved-data replacement. They are
neither retried generically nor used to infer permission.

When the level retry is still in backoff, publish the changed
independent clock/rule files without touching the exact level pair
or its retry deadline. When a real level attempt is due but suffers
the same known pre-primary transient refusal, verify the refreshed
physical level pair and then publish those independent sidecars.
Accept their existing owner baselines only after actual publication;
the level's exact newest bytes, difficulty and physical pair wait
for the existing level retry. If any sidecar is uncertain or an
inode/source proof differs, keep the durable journal and the prior
failure fence. No change to a failure after a primary move or to
ordinary nonpending publication. Weather, border, missing/unknown
sidecars, unnamed held large base, external providers and arbitrary
saved-data names remain outside. The initial grouped refusal is
limited to the additional named case below.

`StockPendingLevelClockRulesTest` uses two actual successive named
metadata families on the ordinary exclusive saved owner. Their two
clock/rule changes are physically published while the old primary
and backup remain exact: in the actual latest raw witness the level
is 356 bytes, rules 785 bytes, clocks 139 bytes. The final level retry
or retained-journal cold recovery restores all three newest files
exactly. A separate real due known level refusal still allows its
clock/rule writes. Unrelated weather is clean-refused before a new
journal batch, and a same-byte foreign rules inode after seal is
refused before physical publication. A known unperformed level
primary move and the existing exact retry case stay mandatory.

The direct native `ordinary_pending_level_clock_rules_fixture.calx`
uses the actual `Saving.start/open_journal/Save.Level/Save.Data`
with the six decoded physical witness documents. Native d41d6e11
executes a real backup-path refusal using a nonempty temporary test
directory, keeps just the level file pending and physically publishes
both independent sidecars after each of the two batches. All six
actual native journal envelopes match the decoded Java witness;
removing only the fixture obstruction and catching up produces the
latest decoded native level and exact original primary as its
previous file. Cross-implementation gzip byte identity is not
asserted; Java raw current sidecars/level and previous image are
verified by the physical Java tests. The existing level pending
retry/held-base/metadata phase tests remain separate, as do
all-file native async save and prune semantics. #1745/#1748 remain
partial.

## Initial named current clock/rule group

The retry proof can now start at the *first* actual grouped ordinary
autosave (level, existing current root world clocks, and/or game
rules), rather than requiring an artificially level-only refused
predecessor. This uses the same exact level pair, typed existing
sidecar images and physical inodes as the previous named continuation
case. The normal initial metadata batch is first synced by the existing
journal owner. Only if its receipt has no held base and all its exact
latest typed rows prove present in the actual named journal can it
obtain pending custody. Recheck that proof before either physical
level publication or independent sidecar publication. If known
identities or a named receipt are unavailable, retain the existing
strict publication path; an actual drift or failed source proof fences
as before. This avoids introducing any new unnamed-base or
partial-sidecar retry authority.

An ordinary known refusal before the primary level move publishes the
already journaled independent clock/rule sidecars and retains the
newest exact level pair. Their live baselines become accepted only
after their actual publication. Further handed metadata snapshots and
the final level retry use the previously proved ordinary owner. Initial
groups containing weather/borders, missing/noncanonical/unknown
sidecars, an unnamed held base, a possibly moved primary, failed
sidecars, providers, and failed journal batches remain outside this
pending custody.

`StockInitialLevelClockRulesPendingTest` proves initial grouped
refusal, new grouped handoff during backoff and eventual exact cold
metadata in the actual local owner. The baseline previous-only group
could not retain the initial refusal; the candidate preserves the
physical previous/primary while the two exact sidecars are on disk.
The observed latest witness is 357 level bytes, 788 rule bytes and
139 clock bytes, with the 361-byte exact previous level. The direct
native companion from the preceding section was rerun against
these six newly exported actual grouped documents: all six decoded
native journal rows and the independently published sidecars, prior
level and latest level match the witness after true physical backup
obstruction and retry.

Actual `OnlineWorldFactory` first grouped live autosave with a changed
global clock, rule and level difficulty now retains the known level
refusal, publishes clock/rule files on the existing metadata lane,
and completes forced retry and cold reopen. Direct postseal
same-byte replaced sidecar inode and CRC-valid changed journal frame
both refuse before any target publication. An actual >8 MiB ordinary
initial grouped metadata save still uses its original strict unnamed
base and never obtains the named retry custody. Prior actual named
continuation, metadata phase and large-base suites pass. This is not
general concurrent autosave or arbitrary file retry.
