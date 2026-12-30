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
are staged before the named journal. On physical publication backup
moves and fences before primary. A known transient refusal can retain
the pending pair only while primary remains the exact original image
and identity, backup either remains exactly original or is exactly the
owned staged former primary, and every surviving stage is proved.
A primary that moved even if its subsequent fence/refusal failed is
not reissued; the existing sticky uncertainty remains. Unknown source,
foreign aliases, missing prior, an unnamed metadata journal base,
managed/provider and broader multi-file cuts do not gain retry
admission.

The newest actual level-only metadata snapshot during backoff enters
the named journal immediately after exact predecessor verification,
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
fresh native server execution. This is the narrow ordinary named
level-only slice compared to the exact upstream source. Native
all-file/player and failed-journal queue, broader metadata cuts,
provider state and written-past stop remain partial; no whole
CAL-2891 closure is asserted.
