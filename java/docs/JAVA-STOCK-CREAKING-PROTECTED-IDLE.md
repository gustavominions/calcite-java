# Canonical saved protected NoAI creaking: private ambient stream

Native references: Calx `0a957126`, CAL-412/#1741 prerequisite.
`world/body.calx:Body.made`; `world/living.calx:Living.made_drawing,
ai_start_as,play`; `world/brain.calx:Brain.made,creaking_sensors,
scan_rate`; `world/mob.calx:Mob.built,readAdditionalSaveData,
brain_read,creaking_ai_start,creaking_check_can_move,base_tick_end,
ambient_wait,ambient_now,voice_pitch`.

For the proven canonical cold creaking, the private body constructor
draws two longs for its UUID and the Living yaw float. Its constructed
Brain's NEAREST_LIVING and NEAREST_PLAYERS sensors each draw with
bound 20. Loading the valid saved *empty* Brain recreates that Brain,
drawing the two same sensor bounds again. This is separate from its
shared level constructor ID and seed. No generic animal/zombie
constructor or artificial Brain is substituted.

Creaking's cold CAN_MOVE=true, ACTIVE=false, and the empty nearest
player memory remain unchanged in the proven no-player NoAI turn:
no activate/deactivate, freeze/unfreeze, attack or travel follows.
Native ordinary Mob.baseTick nevertheless rolls the ambient clock
while health is positive. Draw under 1,000 against the old quiet
counter, then increment; due resets it to -80. Its inactive ambient
sound is hostile-source, volume 1, with the native two-float voice
pitch. Those body floats are drawn even for a Silent body; its level
sound seed is drawn only for an audible sound. The ambient clock is
transient and cold activation reconstructs the private stream.

The actual physical owner extends the preceding strict saved-root
lane to this living case, requiring a real **loaded matching heart
block and UUID**, canonical stock NoAI/empty saved Brain, ordinary
difficulty, complete dry held-air body, no players, no other live
body type or unknown root ordering and one active source column.
Each body and complete search shell must stay in that column and
be separated from every other admitted root: living creakings can
push peers and their interaction is not invented here. The existing
sidecar before-image is checked before any body or sound draw.

Living matched roots retain the exact saved Health/DeathTime and all
other fields. Only their real private constructor/ambient state
advances. A separated canonical orphan in the same known owner
continues the earlier no-ambient ordinary death lane. No ambient
packet recipient is introduced: under this no-player proof the native
sound has none, but the existing level sound-seed stream still
advances. An unheld/unknown or restored-heart dying state, live
players, peer pushing, mixed/unsupported bodies, special Brain and
active creaking behaviors remain outside. This does not set a live
Mob.heart_protects flag, implement TNT/player death attribution or
complete #1741.

## Validation

`StockCreakingProtectedIdleTest` drove 1,200 actual canonical matched
NoAI physical turns across audible and Silent roots, checking raw
private RNG after every turn: six due audible level seed draws and
the same six due Silent body pitch draws without a level seed. Four
constructor/Brain states across initial and cold activation, the
transient clock, stale and inactive cuts, unchanged physical roots
and unchanged ticket demand passed. A separated protected/orphan
pair acts through 20 turns with the orphan physically removed and
no dying ambient draws. A near pair, unheld home, stale sidecar and
present player refuse all draws. The prior physical owner has no
protected ambient level draws after 600 turns. The ordinary ambient
reference suite (4,800 native body-draw ticks), prior orphan/home,
cushion, arrow→sensor→shrieker and retained-corpse regressions remain
green. The creaking-specific constructor/ambient order is
source-derived, not a fresh native executable.
