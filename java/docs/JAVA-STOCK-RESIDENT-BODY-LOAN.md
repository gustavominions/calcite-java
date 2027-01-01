# stock resident transient body loan

Java base 64386a9; native 0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0.
Native Entities.lend_live_row takes the actual row from its owner
store, retaining the identity's home/offset. lend_turn prepares that
body, run_turn uses its actual transient state, and publish_turn
returns the original body and continuation. Merely copying saved NBT
cannot retain its path, body RNG, effect clocks, contact state or
current goals.

The actual Java stock living owner now stores one identity slot per
admitted body. The UUID roster, assigned regional ID store,
ResidentTurns capture, primitive spatial/kin sections, and deferred
effect publication reference that slot, not independent persistent
Mob aliases. Lookup and iteration preserve the actual body identity
and the existing insertion/section/tick ordering.

PreparedMobTurn takes the original transient Mob out of its slot and
owns it through the actual prepare/base/resume/typed post stages on
the same coordinator. A same-coordinator synchronous callback may
resolve the borrowed body through the UUID, entity-ID or section
view; this is the same current body, not a stale copy. A loan does
not expose a mutable body to another thread. A normal settled return,
preparation refusal, death/withdrawal and exceptional callback
unwind return the exact loan receipt once. Retired slot identities
stay unindexed and returning their already-captured body does not
reinsert or construct an entity. Existing partial effects on a thrown
callback are not rolled back; the same previous failure semantics
retain the actual mutated body rather than losing its row.

The special rabbit route retains its former coordinator execution.
The body data, random streams, immutable still-contact read cut,
cache/physics, body callbacks, and typed post ordering are unchanged.
No new body, ticket, worker, player/guest or remote-read authority is
introduced; no NBT rehydration during a loan.

Remaining prerequisites are general immutable terrain, neighbor and
follower cuts for moving/active bodies, slot-level foreign
before-images, worker-local physics/read plans, actual regional
level RNG lending/return, and staged world/event completion. The
loan still resolves coordinator callbacks synchronously and does not
claim the native worker mode, full source revision, or a speedup.

## native and physical checks

ResidentLateDeathGrowthTest exercises the existing movement callback
while the actual body is lent. Its ordinary entity-ID, UUID and saved
NBT lookups resolve the same current resident; a real in-turn Wither
hit changes the borrowed body's health before any late egg logic.
The living and lethal controls reopen from the physical sidecar
without losing growth/egg state. A deliberately interrupted real
movement callback returns the loan, resolves the same entity ID and
UUID afterwards, and consumes no new constructor ID.

Nineteen focused suites passed against the actual production loan
and slot indexes:

* StockResidentOwnerTurnsTest: 48 exact native states and 16 regional
  owner/family queue subsequences; 12 physical cold rows. The prior
  compiled native fixture was also replayed byte-identically.
* StockResidentForeignCutTest: 432 native immutable/fresh queries,
  72 retirement lookups, unchanged FULL holders.
* ResidentNoAiStillContactTest: 420 native projections, 840 actual
  body turns, 42 grounded reset scenes, 98 existing physical
  reopens, four cold current-owner reads, conservative refusals.
* ResidentKinSectionsTest: native acquisition and arrival order,
  144 live lookups across 66 unloads and 66 physical reloads.
* ResidentLocalPeerCarryTest: six physical resident/player scenarios,
  cross-section/owner index movement, uncertainty and re-admission.
* StockFarmFollowParentOwnerTest: 2192 + 640 native physical frames,
  42 cold reopens, 50 actual peer withdrawals.
* StockLivingDespawnOrderTest: 22 physical lifecycles and 62 native
  turns; ResidentDeathLifecycleTest: physical frozen/death18/19/
  removal and cold reads.
* ResidentDespawnPresenceTest: 306 actual body turns and between-body
  index invalidation.
* StockResidentPrimaryMeleeTest: 168 physical cold profiles,
  672 decisions/252 accepted/84 whole and native vectors/source credit.
* StockLivingVoidOwnerTest: 3668 physical native frames.
* StockResidentMotionEffectOwnerTest: 1280 native frames, 320 cold
  physical admissions.
* StockLivingMissingChunkReadsTest: 240 body/RNG frames,
  124 ordered missing-chunk receipts, 48 cold reopens.
* StockZombieMeleeGoalOwnerTest: 660 native frames and 32 actual
  attacks; StockNoAiBreathingOwnerTest: 560 + 96 exact native
  air/body RNG frames and native damage/ordering.
* ResidentSpawnRowsTest: ordinary stock constructor/admission.
* StockResidentCactusOwnerTest: 768 native health/body/RNG frames,
  128 source-bearing damage posts and 32 cold physical reopens.
* StockResidentFreezeOwnerTest: 2792 exact native body/freeze/health/
  RNG frames, 18 damage posts, 26 cold physical reopens.

StockFloatGoalOwnerTest fails in world initialization, before
resident admission, on the untouched base and the patched build
with the same "world is not initialized" exception. It is not
counted as a pass.
