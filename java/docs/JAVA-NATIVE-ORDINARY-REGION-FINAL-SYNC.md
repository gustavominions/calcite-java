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
unknown setting, unjournaled, unsupported direct,
generated/proto, POI, external/new-region, recorded,
plugin and supervised paths retain their existing
synchronous behavior. Existing canonical direct
single-slot terrain saves now also select the exact
same-held fence as described below. A separate subsequent bounded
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
final sync issues exactly one. The original direct route
issued three; the subsequent scoped direct owner below
retains three only in the default and unsupported cases. Reduction is 2/3 or 66.7% in actual MCA force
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


## direct already-owned ordinary FULL terrain

The actual existing StockStorage.save direct route now uses the same
explicit final held-descriptor fence when the existing local
sync-chunk-writes=false+journal policy was selected. It is limited to
exact current ordinary FULL terrain/light/metadata edits in the three
stock dimensions, accepted by the existing ordinaryTerrainBody rule,
with no actual POI plan, entity transfer, saved proto/promotion or
normalization, external or orphan sidecar or new/unknown region.
The edited compressed body fits an inline slot. The selected already
existing descriptor itself checks the inline physical pointer and exact
raw loaded source again. A pre-existing external pointer falls back to
the original synchronous direct writer even if its new body fits inline.

The ordinary direct rescue.terrain intent uses the existing durable
single spatial record and captured time before any physical body.
The original still-held FileChannel writes the exact inline payload
and header, explicitly forces once, and discharges late state before
the caller accepts the replacement current Full or publishes packets.
The normal close still verifies its result. A revoked permit cannot
acknowledge the new holder; any actual failure after the durable intent
uses the existing sticky terrain fence and preserves the journal.
No changes to rescue rotation/provider/publication authority.

StockDirectOrdinaryRegionFenceTest drives a real canonical held
LivePlayWorld stone replacement. Its actual 3x3 halo is nine separate
single-column saved receipts across four physical MCA files, not a
detached metadata-only writer. The default path emits 27 actual MCA
metadata FileForce events; selected direct emits nine (three to one
per region receipt, 66.7 percent fewer actual forces). Every direct
journal contains one exact packed record in the existing halo order,
all nine physical raw NBT and compressed journal records match; default
and selected owners produce byte-identical raw terrain. The witness
holds the identical descriptor from journal-before-body through
written/late to synced/not-late, sees each previous authoritative
holder and no outgoing packet until the whole edit completes. Nine
exact cold documents and an unrelated physical column remain unchanged.

Unsupported direct root change retains three forces; a stale exact raw
source refuses before journal or physical publication. An actual old
external STORED body that recompresses below the inline threshold also
retains the existing synchronous three-force direct path. A real
closed center FileChannel after body/header causes its next explicit
force to fail, does not accept that center holder or emit the edit
packet, and preserves the exact five-record accepted journal prefix.
An observed older physical MCA recovery cut then cold-applies exactly
those five records, retains the unaffected neighbor and archives the
original durable journal bytes. This is not a power-loss simulation.

Native direct source fixture stock_direct_region_sync_fixture.calx
builds pinned actual storage.rescue.Journal and storage.regions.RegionStorage.
One native journal record per direct image precedes physical write,
one retained late file becomes clean only after sync_late, and the
exact native journal remains physically unchanged through that force.
Default static fixture rows SHA-256
5e1f3e50e190820c039d666788ff7960c5eb79290387bfbb5113d3785f8afbea.
Optional input directory from the actual Java test supplies before and
after physical MCA images; the pinned native owner independently writes
all nine complete accepted NBT compounds and rereads each cold, with
27 exact phase/coordinate rows SHA-256
f2ec3f0a3e5bd0af6eddf11f54af0b8aaf1f7f2a3bd9bb091ed9202cf4067491.
The physical native source compares complete decoded tags; raw Java A/B
records and cold bodies compare byte-for-byte. No wall-clock or TPS
speedup asserted. Native asynchronous late sync between arbitrary
reads, long-lived retained folder LRU and independent folder-level
failure continuation still remain outside this narrower policy.
