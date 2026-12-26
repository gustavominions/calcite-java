# Ordinary resident despawn's level-player cut (#1739)

Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`:

* `server/network.calx::players_in_order` walks players still
  present in the level (not removed); `follower_of_with` carries
  dead, spectator and enemy as separate observations.
* `world/entities.calx::nearest_to`, `nearest_player_sq_ro` and
  `ensure_near_players_cache` filter only spectators; neither dead
  nor creative players are excluded. The exact and indexed paths
  have the same despawn distance semantics. The source caches the
  current follower positions and invalidates when membership or
  positions change.
* `world/mob.calx::check_despawn` tests strict distance >128 for
  ordinary removable mobs, strict <32 for reset, and draws from
  the body's own RNG when nonpersistent idle time is >600 before
  testing the random discard's strict >32 distance. Neither an
  absent nearest observer nor a persistent body takes that draw.
  Existing Java ordinary distance rules already preserve that order.

Previously the stock resident owner used the alive-only
combat/tempt/peer observations for its despawn distance. Its
actual listed and active stock zombie owner therefore discarded a
body although a dead, non-spectating player present in the realm
was exactly 128 blocks away. A far living observer made that
difference visible even when the absence of any observer would
otherwise keep the body.

The owner now uses the same level-presence roster already
established by the natural spawn source witness, rather than
inventing another player presence signal. Both scalar and indexed
nearest checks use that roster. Actual membership and position
changes invalidate the indexed distances; removals by runtime
entity identity and updates from the same UUID continue using the
existing owner turn. Combat, tempt and movement peers retain their
separate life-based observations. The threshold, idle RNG, mob
eligibility, action ordering and save/withdrawal contracts are not
changed by this patch.

`ResidentDespawnPresenceTest` uses a real held FULL level and
physical entity Anvil rows:
- four 128 vs next-representable-coordinate-above-128 witnesses:
  both active and listed-only NoAI zombies with one or 13 distant
  living players plus the present dead observer. Persistent
  controls stay and all retained/discarded sets survive a cold
  reopen;
- two non-spectating dead-player removal cases at the actual
  session level-presence boundary, one with scalar and one with
  indexed nearest distance;
- two same-turn updates of the 14-player indexed roster between
  resident bodies, via the existing resident sunlight callback:
  moving the dead observer or forgetting its runtime identity
  invalidates the first mob's cut before the next mob's check;
- a real seeded NoAI blaze reaches idle time 602 over 301 active
  turns; at exactly 32 with the next body roll forced to zero, it
  keeps its body and consumes that draw. Just below 32, indexed
  nearest consumes the next draw, resets idle, and the blaze's
  existing bright-idle update adds two. Spectator, changing-world,
  and retired-player observations do not reset it. Exact body RNG
  snapshots and the physical persistent resident row are checked.

The unmodified owner discards the ordinary zombie in the first
listed 128 witness; the corrected test and existing resident
distance, monster idle, roster, natural obstruction and lifecycle
regressions pass with assertions enabled. This establishes ordinary
stock roster/distance behavior, not complete regional/native mob
turn scheduling, native hidden entities, all despawnable species,
or native active corpse despawn and event ordering.
