# ordinary arrow vertical and interior spatial first hit

Native `src/world/arrow.calx` tick_start, arrow_on and hit_block: aligned
yaw/pitch target, one collision on the actual from+velocity ray, captured
block state, native f64(0.05f32) times signum of each of the three velocity
components as backoff, stops and one native body RNG hit pitch. Native
math/mth.calx octant/table_atan2 and RAD_TO_DEG float rounding independently
evaluated for eight exact spatial vectors.

The existing source-certified ordinary saved arrow now accepts strict
vertical or oblique first contact in addition to its previous horizontal
cardinal slice. The entire same-column swept shell must be held stock air
except exactly one supported full cube (stone or previously admitted
ownerless target). The hit must approach its actual ray face and be strictly
inside that face, more than 1/8 away from all its tangential edges; this
refuses edge/corner ties and competitors rather than inventing a general
flight/collision owner. Velocity remains bounded by L1 0.25–4, and the saved
rotation must already equal native aim; no newly unaligned interpolation,
living collision, source UUID, recipient or access changes.

Native three-axis backoff is applied to the physically held hit; original
captured block state, in-ground lifetime/shake, fixed tracking and native
hit sound are retained on cold reopen. The prior checked same-column
ordinary sensor can receive the same native block-midpoint PROJECTILE_LAND
selector from the actual spatial hit, with exact source UUID/owner,
distance, frequency and travel/activation schedule. The ownerless target's
existing flags3/20-tick physical receipt now also covers both vertical faces
and interior oblique hits, preserving native pre-power saved state.

StockArrowSpatialHitTest: eight pinned raw yaw/pitch vector pairs, two
vertical and six three-axis interior real stone contacts, nine byte-exact
hit sound bodies and RNG snapshots including one oblique saved sensor
selector; nine physical cold reopens, lifetime/rotation tracking, native
sensor travel3/power10/frequency2 then 30/10 turn. Six scoped refusals:
edge, competing solid, misaligned rotation, online roster, unlisted sidecar
and existing impact veto. StockArrowTargetHitTest adds two actual vertical
faces and two oblique hits, total six cardinal + two oblique cases, eleven
exact registered hit sounds and cold timer releases with prior guards.

Source-derived physical fixtures, no latest native executable or official
client comparison, no general projectile/flight/combat or authority
expansion. This extends the #1753 arrow-source prerequisite, not cushion,
mount or complete shrieker revision parity.
