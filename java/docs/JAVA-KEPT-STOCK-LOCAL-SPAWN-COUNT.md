# #1806: stock kept roots' local spawn counts

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:
`server.network::{spawn_state_of,counted_mobs,kept_type,kept_place}`,
`world.entities::counted`, `world.mob::custom_persistence`,
`world.natural::{count_batched,add_mob,can_spawn_global,can_spawn_local,players_near_span}`.

The existing owner counts untouched stock entity rows in its global
natural category count, but it omitted every such row when forming the
local player counts. Therefore a category globally under its threshold
could still spawn around a player who had already reached the native
local cap. Neither the current saved row nor its living AI needs to be
activated merely to observe that count.

Use an immutable local-count projection only for a physical ordinary
horse/skeleton/creeper/spider/slime root: stock type known, valid UUID,
canonical finite position belonging to its admitted entity column,
neither persistence flag set, and native custom persistence not in
question (no vehicle/passenger/leash relationship or custom name).
Malformed/unsupported or ambiguous projected identities are withheld;
no new species, entity ID, AI, permission, save, or chunk admission is
introduced. Only the supplied *published FULL* cut can contribute these
observations. Rows retained in a withdrawn owner's sidecar cannot
participate. Null/legacy cuts keep their prior behavior.

Because the rows already participate in the global count, only the
missing local player charge is added. Do not increase the global count
again. Admission caches only the proven roots and a sparse column index
is removed with retirement. A phase with no eligible category never
consults it. Existing spawn-cost/density order, broader untouched
global/persistence handling, custom/hidden entity semantics and
non-simulated mobs' actual ticking remain separate gaps.

Native reference: the small reproducible fixture extracts the real
Calx `max_per_chunk`, `SpawnState.add_mob`, `can_spawn_global`,
`can_spawn_any_local`, `can_spawn_local` and exact scalar nearby-player
predicate, with fixture-controlled physical FULL and ordinary stock
non-persistent root observations. This is the source cap calculation,
not a full native server run. Two players and the category count remain
globally under threshold while a single player reaches 10 creatures or
70 monsters. The strict 128-block horizontal chunk-center boundary, a
second under-cap nearby player, a count one below cap, persistent root
and FULL withdrawal/re-admission are independent controls.

`KeptLocalSpawnCountTest`: 18 exact native reference cap rows,
27 real owner phases in nine two-player physical scenes (five admitted
stock types; three cases reuse the monster reference), with physical
Anvil unchanged before/after withdrawal, re-open and legacy/null-cut
controls. Three additional physical refused (relationship, mislocated
and bucket flag) projections preserve their prior local path. The old
owner makes an origin attempt where the native local cap blocks it.
