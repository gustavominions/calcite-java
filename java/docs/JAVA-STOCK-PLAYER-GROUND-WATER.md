# Stock held player ground/water turns

Pinned upstream Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`,
compiler `ff3db0fa`. This extends the existing owned ordinary player
dry, water-current and sprint/swim lifetimes without changing movement
packet acceptance or current held-owner authority.

- A physical uniform plain-stone top beneath the whole held candidate
  shell is the only new contact geometry. The actual existing voxel
  collider resolves the displacement and supporting block; its result
  must agree with the single full-cube vertical clip, including support
  retained after the client-owned player's temporary feet snap back.
  No lateral, stepped-up, ledge or unknown contact is guessed.
- Native downward stone restitution happens before Living's emission
  and fluid drag/falling. Native player `owned=false` means the server
  travel does not run owned fall accumulation, damage or HIT_GROUND.
  Resolved displacement (not requested motion) advances the existing
  movement/fly clocks. Actual pre-drag motion chooses swim volume.
  Where actual ground/effect and standing agree on the plain stone,
  native wet STEP plays the swim sound then muffled stone (.05f/.8f)
  using separate level seeds and one empty-receiver STEP read walk.
  Swimming or ordinary free-water emits SWIM instead; all existing
  private RNG lending, source/body-back and temporary/snap order stays.
- A completed wet body may continue into a proved ordinary dry shell
  only with the same current owner/history. Native player_fluids'
  actual empty-fluid section peek is retained before the dry body's
  FULL reads. This closes the otherwise extra UNKNOWN receipt on
  the dry exit and its continuous dry successor. Air recovers by +4
  (capped at 300) before body-back and callbacks, not a second time in
  the generic environment path. The old unrelated dry-body receipt
  remains unchanged.

Native reference exercises actual fluid, Living.travel, restitution,
emission, inside and pose-fit code on the pinned sources. Java runs
the production environment/body source over actual held physical Anvil
terrain, with dry→wet fill, raised submerged stone, real shallow/deep
drain, and existing wet sprint inputs and unchanged accepted motion.
96/96 complete rows byte-identical, including velocity, temporary
position, support/collision, fall, air, random, ordered sounds,
pose/flags, chunk cache and UNKNOWN rows:

`8eb680ac5c32e2a29935df4f633995dfc70fb1f2e3353a588c05016f6e829979`

96 physical cold player states; 68 grounded returns / 28 free;
14 real wet STEP sound pairs, 12 SPLASH; six active swimming-pose
turns; 12 subsequent dry exit body turns. Actual nonuniform support
and lateral obstructions remain refused before new body/RNG effects.

Still outside this receipt: arbitrary slopes/partial voxels, lateral
walls or ledge exit/jump, bouncy and dynamic blocks, differing positive
effect/standing step positions, non-stock fluid/effect or receiver
callbacks, active sprint-to-dry/short-pose exit, unknown input and
client emission history, drowning, unheld or cross-owner movement.
