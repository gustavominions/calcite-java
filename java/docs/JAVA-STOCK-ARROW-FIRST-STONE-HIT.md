# Stock ordinary next-turn arrow stone contact

Pinned Calx `0a957126`, `world/arrow.calx`: `Arrow.tick_start`,
`hit_block`, `play_hit`, `landed`, `tick_end`, and `world/body.calx`
ordinary body dimensions and neutral sound category.

This is only a first-hit saved-body prerequisite, not general airborne
arrow simulation. A canonical ordinary non-pickup arrow, already shot and
left-owner, must have life=shake=0, no saved hit state, a prealigned
native float rotation, and one horizontal axis motion of 0.25..4 blocks
that hits ordinary full stone on its immediate next turn. Its actual
0.5 body sweep plus margin must be wholly inside a previously held
single column, inside the current border, on air/stone alone. The
ordinary owner must also have the complete current active player roster
(empty, as supplied by the existing pre-world player cut), no other
admitted entity owner, no opaque entity sidecar rows in the held native
16-block event footprint, and no block-entity listener or unknown
footprint cell. The existing projectile-impact cancellation gate is
consulted on the exact proven block hit, then the geometry and owner
fences are checked again. No new collision or interaction authority is
granted. A missing or vetoed hit is retained untouched, not simulated
as a free flight.

The native hit position backs off by `f64(0.05f32)` along its motion
sign, saves the stone state, stops motion, sets inGround and shake7,
and draws exactly one body float for the native hit pitch. The existing
held dimension's sound route publishes the registered arrow.hit sound,
neutral category, at the actual backed-off point and takes the normal
level sound seed. The first hit does not yet increment the in-ground
life; later turns use the preceding embedded-arrow owner. No projectile
sound or client pairing is added before the certified hit. Since the
admitted footprint has no listeners or players, this is not a generic
PROJECTILE_LAND emitter, arrow shot or living-target collision path.
The stock save/flush policy remains the existing entity-owner policy.

`StockArrowFirstStoneHitTest`: actual held Anvil terrain and entity
sidecars, pinned native prealigned f32 yaw, exact backed-off position,
motion and NBT, one post-constructor body draw, independent protocol779
sound bytes, next in-ground turn and saved re-admission; eight physical
refusal scenarios including online player, opaque or unavailable owner,
bad rotation, listener, fluid, border and the existing impact veto.
This is a source-rule physical fixture, not native server or client
session evidence.
