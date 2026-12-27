# ownerless stock snowball full dripleaf tilt

Native `src/server/network.calx` block_reacts_as BigDripleafBlock calls
`tilt_leaf(full,true)` (ACT_STEP guard); shot_barred returns false for no owner.
`src/world/block_updates.calx` tilt_leaf/tilt_event: state flags2, source-less
BLOCK_CHANGE only for a changed non-unstable tilt, f32 level random draw times
(1.2F - 0.8F) + 0.8F, registered tilt_down volume1, schedule 100 ticks. An
existing queued key is not refreshed; full-to-full still draws/sounds/schedules
if an actual collider can be hit. The eight pinned full stock shapes are empty,
so no synthetic collision was introduced.

The existing snowball's real first block hit, genuinely absent saved Owner,
same held column, current known entity/receiver neighborhood, existing impact
cancellation and exact post-callback re-ray admit this private source receipt.
No new flight, owner, actor, access or packet audience. At most one existing
isolated ordinary same-column sensor is admitted for a changed full tilt. Native
both posts at the hit block center and the same-time distance tie selects the
source-less BLOCK_CHANGE frequency11 over the later PROJECTILE_LAND frequency2.
No generic projectile-land receiver path is claimed. A same-full hit with
a listener, busy/unsupported rows, new receivers or unknown sidecars are refused.

Java commits the changed leaf and exact saved selector in the same checked
terrain document, then flags2 publication, one draw/sound and original absolute
deadline continuation; same state uses the existing tick key. A refused
physical terrain write retains the snowball's private source receipt and does
not move/process the ball further, emit a burst/draw or release its holder.
The existing entity sidecar checkpoint drains that continuation before removal.
Retry is once; no claim of an atomic crash transaction across terrain/entity
files. The native scheduled tilt owner handles eventual full-to-flat release.

StockSnowballDripleafHitTest: 24 real collider hits across all facing/wet and
none/unstable/partial states with eight full noncolliders; two actual isolated
sensor cases, one with physical state+selector write refusal/retry, source-less
frequency11 with three travel ticks / power10 then 30/10 reset, and cold saved
state/timer release. 26 real admitted hits and 26 cold resets, 52 exact native-
format registered leaf sound bodies/draws (plus existing sensor draw pairs),
old 10-tick keys vs new 100-tick keys, six refused source cases. Tests use pinned
source rules and physical Anvil CAS, not native executable or official client.

Out of scope: player/mob-owned projectiles, generalized projectile event
routing, arbitrary new receiver combinations, other projectile classes,
source revision completion.
