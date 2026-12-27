# journaled ordinary inline region final sync

CAL-2864 (#1779), D2665, native 0a957126. Native
RegionFile with sync-chunk-writes=false keeps written
state until explicit sync or close; external sidecars
are separately synced. The native RegionStorage owner
can keep 64 region handles and sync late ones between
other I/O, with a first-loss latch for the whole folder.

The Java ordinary existing FULL inline region pass now
supports a smaller real world-owned source slice. Only
an opt-in ordinary vanilla, rescue-journaled stock
owner that has not opened its dimension storage enables
the same-held-descriptor final fence. In actual online
startup, server.properties sync-chunk-writes=false
selects this policy for ordinary unrecorded, unsupervised,
nonplugin worlds with an owned rescue journal. The
startup diagnostic explicitly states that only ordinary
journaled inline region passes coalesce forces and
other writes remain synchronous. Default true,
unknown setting, unjournaled, direct single-slot,
generated/proto, POI, external/new-region, recorded,
plugin and supervised paths retain their existing
synchronous behavior. A separate subsequent bounded
existing stationary stock item sidecar group is
described in JAVA-NATIVE-ORDINARY-ENTITY-FINAL-SYNC.md;
other entity writes remain synchronous.

The existing ordinary region capture is still limited
to existing typed FULL inline slots, exact source bytes,
no external/orphan sidecar or pending entity/POI transfer,
the original bounded packed-byte and request limits,
exact source journal generation and epoch, permit check
and world lease. The owner opens the existing physical
region only, never creating a disappeared file. Complete
ordered journal frame is durably appended before any
body/header write. A non-per-write-durable handle writes
the same packed batch, then the actual same still-held
FileChannel performs an explicit force(true) before
the definitive region receipt, clearing native late
state. Final permit validation and normal close still
precede acceptance. No other region can overtake the
original owner publication or allow an early journal base
retirement. A lost explicit fence, close or post-journal
failure uses the existing sticky world save fence: no
healthy receipt, no journal retirement, exact cold replay.
This is narrower/stricter than native's continuing
other-region writes after a folder-level loss.

Physical JDK21 JFR test on the actual SavedWorldStart
ordinary region worker compares equivalent exact B→A
two-slot saves (same native DATA_VERSION and packed
journal bytes). Default ordinary batch issues three MCA
metadata forces (body, header, close); selected same-held
final sync issues exactly one; existing direct save remains
three. Reduction is 2/3 or 66.7% in actual MCA force
calls, not a TPS or wall-clock benchmark. The witness
reads the exact durable journal before the first physical
body, verifies unchanged region then; observes both
intended held-file bodies with late=true after writing,
and the exact same handle with late=false after its
explicit successful sync. Exact durable journal order,
cold owner/physical chunk bytes, unrelated slot preserved.

Five actual halted child JVMs at the journaled,
written-before-force, synced-before-receipt, returned
receipt and observed earlier-region resurfaced cuts
prove actual saved-region cold recovery. Differing
bodies archive the complete original journal; matched
ones durability-reissue then normally retire. The real
closed FileChannel after the body fails its actual next
force (not a simulated result), yielding no receipt or
healthy close and retaining the original durable
journal. The next cold startup restores exact bodies.
Unjournaled activation, policy selected after storage
opens, and revoked coalesced-stage permit refuse before
any physical source or journal mutation. Separate actual
loopback online boot with full pinned local assets and
no clients checks false+journal selects the bounded
policy; true+journal and false without journal do not.

Native long-lived LRU, async late per-file worker
scheduler, independent folder loss without world-wide
fence, and complete sync-chunk-writes=false behavior for
all terrain/entity/POI paths remain out. The halted-JVM
and observed earlier-file cuts are not power-loss
injections or proofs.
