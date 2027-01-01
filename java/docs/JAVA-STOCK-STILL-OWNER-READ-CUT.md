# prepared owner read cut for neutral stationary living contact

Java base 066c468, native 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0,
compiler ff3db0faa92327a95489169732761d34c24ce9a7.

Native Level.mob_terrain/mob_view provide a held terrain image for a
prepared mob. Body.finish_moves and inside.walk still visit the
deflated stationary endpoint in Z, Y, X order when NoAI disabled
travel. Dry climbable center contact, web and berry reset/multipliers
are applied before fall settlement; a grounded flag alone is not
permission to reset fall or suppress native landing.

The Java prepared living body now captures an actual immutable local
read cut at the stationary contact continuation, **after** its original
base, ambient, damage, and effect callbacks. Earlier capture at the
top of the mob turn would observe the wrong terrain or peer state.
The current published home must cover the actual enlarged shell;
unpartitioned/cross-owner cases retain their existing coordinator
path. In whole mode the current source remains whole. The existing
stock body, isolation, held-column, opaque-root, border, shape,
fluid, and exact support checks remain in force.

The bounded candidate cut contains immutable AABBs of the existing
same-home section residents and the actual current follower roster.
Its isolation predicate consumes those values. A different-home
candidate or too many rows declines this cut, retaining the previous
coordinator implementation rather than inventing empty foreign data.
This is a synchronized current-follower snapshot, not a general
foreign before-image or new follower/vehicle/peer admission.

The actual held stock geometry traversal already checks every cell
of the complete stationary shell. The new cut transfers the exact
deflated endpoint state array sampled during that traversal; it has
no live world, chunk or mutable fluid delegate. It is available only
with the genuine LiveFluidCurrents bound to that same LivePlayWorld.
All shell cells were already proven dry from the pinned registry;
fluid elsewhere in a section cannot change this endpoint's immersion.
The prepared contact consumes those state values through the same
native signed stationary walk and BodyKinematics.fall. The ordinary
grounded reset condition is unchanged. The existing native cache
read plan, acceptNativeResidentReads, rain and typed body completion
retain their original sequence against the current owner. No
callback or terrain publication intervenes between capture and
consumption. Custom and nonlocal reads keep their former path.

## physical and native evidence

Re-executed the pinned source extraction in
tools/reference/reproduce-resident-noai-still-contact.sh with the
pinned compiler and official bundle. All 420 native rows reproduced
the sealed reference exactly (SHA-256
3126ec92386c4a0807eada8e5bcd963abbcbc0a4f2b34d88572c9d45ee2bd534).

ResidentNoAiStillContactTest: all 420 native stationary contact
projections, 840 actual body turns, 56 physical Anvil restarts.
Seven source-admitted stock species, air, nine climbable states, web,
four berry ages, and edge/center/upper/no-contact geometry. Each
initial ordinary body turn demonstrably consumes the new immutable
cut. The 42 grounded reset-before-fallOn scenes likewise consume
the cut and survive 42 physical cold restarts; 8 grounded and 5
general refusal controls do not acquire it. A separately captured
web read remains web after a real edit to air; a fresh live body
turn consumes the new air and preserves its original fall.

Four actual ordinary cows in two existing forced-ticket regions:
same-home neighbors, real follower overlap, three positive snapshots
and one conservative snapshot refusal on the first turn, four new
snapshots when the follower moves away, and four more after physical
unload/reopen. The refused snapshot still permits its old independent
coordinator fallback and native reset; there are no new FULL demands,
holders, body insertions or foreign effects.

Eleven focused other suites pass: StockResidentOwnerTurnsTest
(48 native per-owner states); StockResidentForeignCutTest (432 exact
immutable reads); StockResidentRainReadOwnerTest (32 native
weather/FULL/BIOMES turns); StockNoAiBreathingOwnerTest (560+96 native
body/oxygen and RNG turns); StockNoAiGroundWaterOwnerTest (128);
StockNoAiBubbleOwnerTest (320); ResidentLocalPeerCarryTest (6 actual
scenarios); StockResidentMotionEffectOwnerTest (1280);
StockLidLivingFallOwnerTest; StockLivingMissingChunkReadsTest
(240 frames, 124 ordered UNKNOWN receipts); StockLivingDespawnOrderTest
(62 actual native turns).

This is the actual bounded stationary dry owner only. Generic
worker terrain and full native follower/neighbor cuts, arbitrary
foreign bodies, concurrent body mutation, live world/event
reduction, regional RNG, and general active movement remain
separate prerequisites. No worker execution, broader source or
performance claim.
