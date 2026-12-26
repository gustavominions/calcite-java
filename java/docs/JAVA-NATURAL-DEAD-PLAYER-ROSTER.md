# Natural spawn's non-spectator player roster (#1806)

Native source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
#1806/CAL-3203. `server/network.calx::level_players` takes
playing players in the realm that have not been removed, retaining
both their `spectator` and `alive` facts. In
`world/natural.calx::SpawnState.new`, only spectators are omitted
from the active local-cap index. `nearest_player_spawn` likewise
tests only spectator status, returning no spawn position when any
such player's squared 3-D distance is <= 576. The faster index
retains a separate Alive fact precisely for its other
`any_alive_within` consumer. A dead nonspectating player still
in the level therefore matters to these ordinary spawn caps and
distances even though it is not an attack target.

Previously the actual Java natural-spawn owner got its positions
from the resident combat/tempt/peer movement roster, which
excludes dead players for those purposes. It now has a
separate natural roster of the already observed loaded players
that are not spectating or crossing dimensions. Both dead and
creative players enter this stock natural nearest/local-cap cut.
The existing player profile/identity/position source, owner
turn clearing, removal, same-UUID new runtime entity, candidate
ordering and combat/tempt/peer movement rosters are unchanged.
The later #1739 despawn source witness reuses this same presence
cut for nearest-player distances and indexed cache invalidation;
see JAVA-RESIDENT-DESPAWN-PRESENCE.md.
No new login, authority, player action or native cap/stream
ownership is introduced. Alive-specific special spawners,
hidden/removed native player representation and all scheduler
differences remain separate.

`NaturalDeadPlayerRosterTest` passes:
- exact dead player 24-block exclusion vs next representable
  coordinate above it through actual stock attempt kernel: zero
  vs three closed biome reads, with the same deterministic origin
  tape, no construction;
- local cap charges to live and dead non-spectators and the
  dead player's available capacity on a shared chunk;
- the separate ordinary Alive peer/AI roster is unchanged;
  the native spawn-room blocking projection now uses the
  natural player's body box, including a present dead player.
  Spectator, unload, realm transition, leave, respawn and
  end-of-turn clearing have the expected natural membership;
- actual `tickOwnedNatural` over a held FULL Anvil column:
  dead non-spectating alone (survival or creative) allows the
  ordinary origin attempt, excluded observations prevent it,
  respawn and teardown work without spawning or writing entities.

The earlier owner fails the dead-player inclusion immediately.
The new test plus nine existing spawn, player-turn, target and
corpse-cap suites pass with assertions enabled, including the
previous FAR 256 pair/502 NBT, 32 continuation, and 12 physical
terrain admissions. This is a stock-source position/cap owner
witness, not a native full natural spawn / official client trace.

A detached resident regression exposed a previously introduced
dry-motion witness dereferencing a missing LiveItemEntities
owner. The held peer/column proofs now refuse absent owners
(simple vertical, extended corpse, and stationary low-range
alert lanes), preserving the existing detached fallback rather
than treating absence as proof. ResidentSpawnRowsTest now passes.
