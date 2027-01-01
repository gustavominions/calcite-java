# stock resident yielded effects

Source: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
`world/entities.calx` (prepare_mob, lend_turn, run_turn, publish_turn,
yield_turn, apply_turn), `server/network.calx` (run_mob_turns,
finish_tick_one). This advances the real resident-slot continuation
without assuming that ordinary Java owners can run the native split
entity mode.

The prepared body now **yields an actual typed result** instead of
calling its own final live-world publication. For every already admitted
stock non-rabbit source turn, the coordinator consumes that result before
visiting another body. It owns:

* inactive park (including no tick and no despawn), return of an unsupported
  body to the original held save, and despawn retirement;
* ordinary body/ground/moved-ground completion, including the real
  hit-ground callback before endTurn/age/dirty acknowledgement;
* terminal death removal and death notice, including the previously
  distinct slime-split handling; and
* the conditional late slime-only below-world removal, tested **after**
  the actual ground post, not guessed from a pre-publication position.

The result carries the original source column, destination for the moved
completion, exact terminal kind and one deferred effect-visibility bit.
It borrows the actual stable source body slot and clears all fields on
return. A single turn-owned reusable receipt means no new per-body
completion allocation. The stage `YIELDED -> REDUCING -> SETTLED`
enforces one consumption; an existing callback failure unwinds the body
loan without replaying the callback or undoing an already accepted mutation.
The terminal retirement no longer happens within the body stage.

Already established damage, loot, movement, terrain acceptance, growth
and immediate sound callbacks remain inline at their original cut. In
particular the production sound sink in LiveSimulationHooks consumes a
shared positional packet seed; moving those callbacks across growth,
damage or another sound-producing receiver would change the observable
order. This is not a claim that every native MobEffect payload is detached.
Deferred effect visibility still commits after the fireball phase.

## native RNG ownership boundary

`server/network.calx:34651` explicitly specifies the ordinary level's
vanilla-order single pass and one level random, irrespective of distant
players. The region streams are selected only in the separate
`split_entities` mode. In that mode `EntityRegions.split_streams`
forks children from the parent's retained raw state (before retirement);
`merged_random` restores the surviving owner's stream to the level.
`run_mob_turns` lends the same stream across worker stages, coordinator
resumes and player cuts. The Java stock level random is still shared by
real weather/spawn/scheduled/body callbacks, not a separate split-entity
scheduler; the region spawn stream helper is not that scheduler. Forking
a second Java regional entity stream would silently change ordinary body
and terrain RNG order. No such fork, alternate admission, new owner mode,
parallel mutation, or performance claim is introduced.

## physical and native checks

ResidentLateDeathGrowthTest now exercises the actual ground post against
the still-lent source body, after late growth or a real egg admission.
It verifies exactly one post in both living and lethal movement controls;
a deliberately interrupted movement has no post, and interruption of a
real ground post leaves the same borrowed body, preserves the already
accepted egg, creates no new body admission, and consumes no duplicate
receipt. The physical Anvil save/reopen controls are unchanged.

Native source owner-turn reference was rerun from the existing pinned
Calx executable (SHA-256 of its 48 reference rows:
`19ae021727824f611a399c3d344bdc4fa6d55cd55e53ba3cda19b42a90c76878`).

Nineteen focused runs passed: late death/post (including two interruption
paths), death lifecycle, listed despawn, indexed despawn presence, damage
over time, native despawn order, native void life, owner turns, NoAI
stationary contact, NoAI breathing, resident primary melee, follow parent
(including meal growth), cactus, freeze, motion effects, foreign cut,
missing chunk reads and zombie melee. These include 48 exact source-owner
states, 420 stationary native rows/840 physical turns, 432 current/frozen
foreign queries, 3668 physical void frames, 2792 freeze, 768 cactus,
1280 motion-effect frames, and 2192+640 follow-parent/meal-growth frames.
All were run with assertions and the pinned stock registry/assets.
