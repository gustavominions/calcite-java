# Natural spawn room before physical death retirement (#1806)

Native pin Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1806/CAL-3203. The actual resident placement check is
`world/natural.calx::valid_position_for_mob` / `spawn_room`:
after the constructor and level yaw draw, it tests the new
mob's fluid-free box and `maker.unobstructed`. In
`world/entities.calx::entity_blocking_box` / `unobstructed_in`,
an accessible mob blocks building while its body is not removed;
this does not test health/Alive. The native
`server/network.calx::level_making` similarly supplies
non-removed non-spectator player blocking boxes (not Alive-only).
This is specifically spawn obstruction, not general hard
entity collision, targeting or despawn.

The Java ordinary spawn-obstruction owner previously skipped all
zero-health residents and used the AI/peer Alive player roster.
It now includes the known admitted resident body until actual
retirement, and uses the already established natural-only current
level player body's AABB. The actual owner phase also passes
the current published FULL count cut to the same obstruction
query, so a withdrawn-but-not-unloaded known resident does not
block from outside that cut. Constructor/yaw order, finalization,
cap arithmetic, body life cycle, actual session-presence flag,
general physical peer collision and AI/tempt/despawn rosters are
unchanged. No custom/hidden/UNKNOWN entity admission, opaque
hard-collider support or broad native spatial-query parity is
implied.

`NaturalCorpseObstructionTest` reads an actual saved dying cow
from Anvil and uses a real held stock mycelium terrain column,
a pinned mushroom-fields spawner and explicit caller RNG tape.
Three packs of four reach the same spawn position: the candidate
consumes all 12 actual resident constructors/yaw draws and three
pack floats, but no Mob.finalizeSpawn random doubles and no
admissions, because the corpse still occupies the room. The
old owner admits one mooshroom there. Strict touching AABB is
not an overlap; an explicit empty published cut excludes the
known row. After actual resident retirement, physical Anvil
write and new holder/owner reopen, the same position admits one
mooshroom (two finalization doubles). Present dead player body
blocks the spawn-only room, whereas spectator or removed-but-
loaded body does not. The dead-player natural roster fixture is
also updated to reflect this separate native spawn-room rule.

New suite and nine existing worker/owner/phase/selector suites
pass with `-ea`, including 96/1359 mixed-category owner tapes,
320 candidate tapes, 256/502 FAR saved pairs, 32 monster
continuations, 12 held grass-column admissions and the earlier
corpse population/withdrawal and player-turn fixtures. These
are focused stock-owner checks, not a compiled full native
spawn run, official-client test or full server TPS claim.
