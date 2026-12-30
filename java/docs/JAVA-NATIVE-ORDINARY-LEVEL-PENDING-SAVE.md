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
