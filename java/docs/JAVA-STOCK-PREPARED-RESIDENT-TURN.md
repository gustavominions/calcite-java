# prepared stock living turn continuation

Java base b5ced07, Calx 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
Native Entities.prepare_mob resolves its current body and owner reads,
checks despawn before baseTick, then gives the actual body to the next
stage. Native lend_turn retains live transient state rather than saving
and re-reading NBT. Native run_turn/publish_turn separate the prepared
body from later typed completion. Native pre- and post-tick effects
have their own order.

The existing Java living owner now has an actual coordinator-side
continuation under the published home turn plan. A single reusable
PreparedMobTurn borrows the existing transient body on its existing
owner thread. The body already holds its AI/path state, randoms,
impulse, contacts and prior native-source receipts; none are re-seeded,
copied through NBT or reset for the stage boundary. The state machine
is PREPARING -> BASE -> TRAVEL -> SETTLED, or a terminal put-back /
completed body before travel. The original special rabbit route is
unchanged. Source acceptance and current follower distance (the
immutable already-read DespawnCut) are evaluated exactly where the
actual owner checked despawn, with its existing body RNG. Inactive,
discarded, unsupported and dying roots do not accidentally re-enter
the travel stage.

The base stage retains the ordered descriptor/fire/void/air/living
timers, prior attacker memory, damage and effect callbacks. The
post-base TravelCut contains the actual already sampled blaze wetness,
sun gate, entry box/fall state and level darkening, after equipment
refresh. The actual lazy per-level sunlight/darkening sampling is
retained. The prepared body's AI and movement continuation consumes
that cut synchronously; it still resolves all later dynamic reads and
callbacks at their previous places against the live coordinator.
No immutable general terrain or follower snapshot is asserted.

Typed BODY, GROUND and GROUND_MOVED completion posts settle the
existing body's impulse/equipment/tick age and physical dirty
columns once, with the same ground-event-before-body order. Ordered
terminal corpse retirement, unsupported hand-back and actual callbacks
still occur at their old boundaries. Deferred effect visibility
remains after the complete body/fireball pass, not at preparation.
No body, auth, permission, holder, ticket, RNG, callback or source
admission is broadened.

## regression evidence

Actual physical and source-native tests compiled and executed against
the extracted owner, not a detached fake body:

* StockLivingDespawnOrderTest: 22 physical lifecycles / 62 native
  turns, peaceful/distance/death/burn, persistent and listed controls.
* ResidentListedDespawnTest, ResidentDespawnPresenceTest (306 actual
  turns and between-body follower index invalidation).
* ResidentDeathLifecycleTest and ResidentLateDeathGrowthTest: saved
  death18 -> death19 -> physical reopen -> event60/removal, actual
  lethal landing and movement-time Wither, no duplicate egg/age effect.
* StockResidentOwnerTurnsTest: 48 exact mixed native head states,
  16 native queue sequences, twelve cold physical residents, unchanged
  holders. Prior compiled native witness replayed byte-identically.
* StockResidentForeignCutTest: 432 exact frozen and cold native reads.
* StockLidLivingFallOwnerTest: exact physical signed deferred lid
  landing, one soil draw before damage.
* StockResidentMotionEffectOwnerTest: 160 routes, 1280 native frames,
  320 cold physical re-admissions.
* StockResidentRainReadOwnerTest: 32 native resident weather/read turns
  and exact cold bodies.
* StockResidentPrimaryMeleeTest: 168 physical cold profiles, 672
  decisions/252 accepted/84 whole, exact vectors and source credit.
* StockFarmFollowParentOwnerTest: 2192 + 640 physical native frames,
  42 cold reopens, 50 peer withdrawals.
* StockLivingVoidOwnerTest: 3668 native physical frames.
* StockNoAiBreathingOwnerTest: 560 + 96 native oxygen/body RNG frames,
  20 cold admissions.
* StockZombieMeleeGoalOwnerTest: 660 native frames/32 actual attacks.
* StockLivingMissingChunkReadsTest: 240 native body and RNG frames,
  124 ordered UNKNOWN receipts, 48 cold reopens.
* StockShallowLivingWaterTest: 64 native poses/velocities and 16 cold
  reopens.
* ResidentZombieSunburnTest: 15 physical Anvil cases, native burn
  gate and post-travel f32 draws using the pinned server bundle.

StockResidentRainExtinguishTest fails before body admission with
"world is not initialized" on both the untouched base and this patch;
it is not counted as a passing regression.

This is a coordinator prerequisite, not worker availability: native
owner terrain/follower snapshots, exact cross-owner body-before-images,
prepared neighbor facts for every admitted goal, worker-local
read/physics state, regional level RNG and staged typed world/plugin/
terrain changes still need their real owners before any concurrent
body runtime. No whole revision, playability or measured speed claim.
