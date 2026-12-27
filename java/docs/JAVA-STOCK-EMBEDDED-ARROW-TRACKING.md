# Stock embedded arrow tracking

Pinned Calx `0a957126`, `src/world/item_tracker.calx`:
`Tracker.of_arrow`, `Tracker.run`, `add_entity_with`;
`src/server/network.calx`: `track_arrow`, `pair_arrow`, `owner_among`,
`in_sight`; `src/world/entity_data.calx`: `arrow_data`.

Only the physically witnessed, previously admitted ordinary embedded
arrows enter the existing prepared peer output path. Pairing follows the
same sent/listed held-chunk predicates as fixed frames, capped by the
native four-chunk horizontal range (ordinary 100% broadcast setting) and
the client's current view radius. The owner first filters range and
recipient chunk gates before reading the physical contact shell. No
recipient, command, attack, pickup or authenticated interaction admission
is changed.

Pairing is bundle delimiter, AddEntity type 6 with zero velocity, packed
pitch/yaw, head=0 and admitted source entity ID, EntityData slot 10 boolean
true (inGround), then closing delimiter. Only the nondefault field is
sent. A read-only map of the already active player IDs is captured at the
cohort barrier before peer turns; the viewer's own existing ID and the
admitted local resident/item identities supply the remaining resolved
cases. Unresolved owners produce 0. No extra identity or packet
recipient is admitted by this data. It is never used to authorize an
operation.

The existing embedded arrow owner advances its own transient tracking
turn count, distinct from saved life. Native arrow interval 20 emits
PosRot, including zero displacement and unchanged rotations, at counts
0, 20, 40, etc. Suppress duplicate sends within the same owner turn and
do not replay old motion to a newly paired viewer. Expiry, unlisting or
range exit sends RemoveEntities just to already paired viewers; a
renewed UUID under a different runtime entity ID retires old before
pairing anew. Dimension reset clears per-viewer pairing. No airborne,
falling, new impact, pickup, custom metadata, guest behavior, stock
client launch, or arrow-to-vibration pipeline is claimed.

`StockEmbeddedArrowTrackingTest` runs physical Anvil owner load, tick,
expiry, save/reopen and the real tracker with two viewers. It compares
protocol 779 body bytes independently (bundle, spawn, inGround metadata,
PosRot at native counts 0/20/40, removal), positive/negative packed
rotations, known/unknown owner IDs, first-pair and late-join phases,
sent/listed/radius/frozen-turn refusal, expiry, and renewed network
identity/reset. It is not an official client or native server session.
