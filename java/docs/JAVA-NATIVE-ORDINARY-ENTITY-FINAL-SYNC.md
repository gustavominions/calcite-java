# journaled existing ordinary entity inline final sync

CAL-2864 (#1779), D2665, native 0a957126. Extends
the bounded real sync-chunk-writes=false ordinary
terrain final-sync prerequisite to a separate current
stock entity region owner. The actual ordinary
SavedWorldStart.stockEntityStorage now passes the
same opt-in only to the three declared stock dimensions
and only with its actual durable journal callback.
No other constructor or caller-supplied generated/
compound journal callback can select it. The online
startup notice describes both narrow scopes explicitly.

Each actual selected physical entity region group
contains at most 16 existing nonempty inline source
sidecar slots, <=16MiB packed data, with one ordinary
stationary unowned stone item each. The UUID/position
and item identity match before and after on retained rows; exact typed
age/count/health/pickup delay and ordinary optional
shared-body fields are supported (zero motion,
finite rotation, zero fall distance, typed ground,
portal and invulnerability counters). There is no
data normalization or new entity admission here.
Unknown/custom/rider/owner/relocation/moving states,
extra rows, different UUID/item/position, other clears,
new slot, external/orphan sidecar, unknown journal
callback and over-bound groups retain the prior
per-write durable physical path for the whole group.
No broad provider or entity API change.

The original source read/digest and actual owner
codec remain unchanged; read-only physical selection
requires existing inline slots, then exact original
body digest and sidecar absence are rechecked on
the actual held writable descriptor before any
payload. The ordinary grouped journal callback
successfully appends its exact ordered source rows for
all affected regions before the first body. Each
selected region uses one physical held existing
descriptor, same packed publication and explicit
force(true) before any successful result. The
ordinary close still occurs before the result
is delivered. Native late state clears only on this
explicit force. A failed force prevents returning a
successful entity flush, later groups remain
unpublished, and the actual enclosing saved-world
owner's existing failure fence retains the full
original journal for cold recovery. No postponed
reopen/force or early acknowledgement.

Actual JDK21 physical fixture seeds three existing
stationary stone item sidecars across two MCAs,
then runs the real LiveItemEntities activation,
stationary tick and flush through the actual
SavedWorldStart.stockEntityStorage and
StockWorldRescue.entities callback, with a detached
stationary-air movement fixture (not a new live
entity authority). Three real complete source
records ordered by the existing owner, exact
UUID, position, count, age+1, shared-body saved
fields and other same-region item/terrain unchanged.
Default and coalesced actual live tick raw recorded
body bytes are identical. JFR measures default
three MCA metadata forces per region (6 total),
coalesced one each (2 total, -66.7%); unknown
retained body groups remain three each. Same
held object and late-before/after explicit force
are observed; durable exact source exists before
the first physical body. This is a change in
sync call count, not a throughput/TPS claim.

Six actual halted child JVM cuts: journaled
before first body; first written before force;
first synced; second synced; receipt; and
resurfaced-earlier first physical region. Every
cold actual entity owner recovers exact source
bytes without losing the unrelated slot or terrain.
Actual closed FileChannel before its next force
raises the physical error, prevents next region
publication/healthy close or journal retirement;
the actual entity flush uncertainty path retains
the source and next cold owner restores exact
bodies. Three additional real direct control
groups show nonterminal clear, new inline slot and the
caller-supplied wrapper around the production
journal callback keep original exclusive direct
write behavior. Separate online config startup
continues to test the false+journal / true+journal
/ false unjournaled selection without clients.

This additional bounded owner does not implement
the global native 64-handle LRU or late-region
worker scheduler, all entity/terrain classes,
native independent-folder loss continuation,
provider storage or full sync-chunk-writes=false
equivalence. No power-loss simulation or proof.


## terminal ordinary loose-item expiry

The native `ItemEntity.tick_after` removes the item
at age 6000, `Saving` records an absent entity body
as a zero-byte spatial intent, and `RegionStorage.write`
flushes any body batch at each clear before issuing
`RegionFile.clear` with the same sync policy.
`RegionFile.clear` marks the header written and the
late descriptor remains eligible for `sync_late`
even in a region with only removals.

The existing ordinary bound entity sync owner now
also selects a canonical single stationary stone
source at exactly the last live age (5999) if its
next slot is absent. Inline exact clear witnesses,
complete ordered journal callback, held physical
digest and absent external sidecar rechecks, region
size/identity limits and shared failure fencing are
unchanged. No generic clear path or storage admission
is broadened. Other ages and unknown/moving/external
sources still take their original durable write path.

`StockEntityExpiryRegionFenceTest` exercises the actual
LiveItemEntities expiration and ordinary journaled
flush with three rows: one expiry and one survivor
in region 0, one expiry alone in region 1. The
actual Calx fixture
`java/tools/reference/stock_entity_expiry_region_sync_fixture.calx`
uses `write_entities`, `Journal.add`, `RegionStorage.write`
and two explicit `sync_late` operations; it reads the
real Java before/after MCAs. All four cold source
slots match as decoded NBT, including two absent
tombstones, age+1 survivor and independent neighbor.
Native source intent stays unchanged through both
forces. Java default and coalesced survivor bytes
are identical, independent neighbor and terrain
are untouched.

JDK21 JFR metadata forces: mixed MCA 4→1, clear-only
MCA 2→1 (6→2, −66.7% total); retained unknown-field
mixed source remains 4 while the other canonical
region uses 1. Three real halted process cuts
(first written, second synced, and completed receipt),
a resurfaced earlier physical header/body fixture
at the first cut, and an actual closed-channel force
failure replay exactly from the retained journal.
Failed force keeps the subsequent physical region
unwritten and forbids checkpoint retirement. A healthy
fully drained ordinary entity save retires its old
source journal only after the final force/close.
Existing nonterminal clear/new/override controls and
empty-sidecar regression still pass. These are scoped
physical durability and sync-count results, not a
throughput measurement or broader #1779 closure.
