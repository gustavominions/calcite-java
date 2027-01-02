# stock farm fluid boundary

Calx source revision `0a957126` and compiler `ff3db0fa`.
This is an extension of the existing ordinary saved adult cow, mooshroom
and pig FloatGoal owner. It is not a new entity admission, a water path
finder, or a general live-mob simulation claim.

## source

* `Body.update_fluids_pushed`: source fluid observation from actual held
  blocks, flow heights/currents, first-tick exemption, previous base
  wet latch, splash RNG and event before the current impulse.
* `Living.breathe`: stock zero oxygen bonus, current eye fluid, air
  decrement or +4 refill, bounded positive air only.
* `Mob.float_goal`: complete vs partial passes; partial retained JUMP
  can still draw on a dry tick but does not add a liquid impulse there.
  WaterAvoidingRandomStroll draws both wet fallback searches as before;
  on dry land draws the distinct native probability/dimensions.
* `Living.travel_in_water` versus `travel_in_air`: actual entry fluid,
  current-before-snap, .04f32 jump, airborne neutral complete sweep,
  f32 drag and native fluid-falling adjustment. `Living.emit` uses its
  actual resolved motion, nonpersisted distance, next step, and wet
  swim sound/RNG/post. Deferred inside fluid contact controls fall
  distance even when the entry was dry or endpoint is dry.

The source's physical held candidate is checked before any RNG, sound,
event or read-plan commitment. It uses the existing real FluidCurrents,
native held read planner, collision owner, actual source UUID and normal
body receipt publication. Only a previously selected uninterrupted
Float constructor stream is continued; an unproved turn retires it.
No new actors, current peer admission, tracked audiences, terrain
mutations, source reseed, or permission changes. A genuine successful
Stroll path, grounded collision, lava, bubbles, exotic/waterlogged
geometry, damage from depleted air, and unowned receivers remain outside
this receipt. Successful wet navigation needs the native
GroundPathNavigation canUpdatePath/in-liquid search start, floating
surface temp-position and retained controls owner; the dry path is not
substituted.

## exact comparison

`java/tools/reference/stock_farm_fluid_boundary_fixture.calx` invokes
actual native `Mob.loaded` and `Entities.tick_next` on 36 ordinary
routes (three species, three actual fluid arrangements and four seed
streams), 2,592 source turns. The native output is sealed under
`stock-farm-fluid-boundary-source.tsv` (5,184 rows). The Java
`StockFarmFluidBoundaryOwnerTest` drives the real held runtime on the
same physical Anvil columns and compares raw f64/f32 body motion,
look/body rotations, native selector/RNG/ambient clock, air and health,
fall, actual ordered sounds, corresponding movement receipt names and
the four native FULL cache slots plus ordered UNKNOWN tickets. All
accepted per-turn entity roots are physically flushed and read.
Each route's final accepted Anvil region is byte-for-byte cold copied
and reopened with a fresh constructor to verify the saved UUID, pose,
motion, fall and Air, without restoring transient goal/RNG state.
The terrain stays byte-identical and the existing nine FULL holders
stay unchanged.

* 1,566 exact accepted turns; 1,467 wet and 99 dry.
* 21 splash and 12 swim sound/event receipts; 582 horizontal current
  frames; 173 oxygen decrements and 50 refills.
* 36 cold physical endpoints.
* 18 explicit native ground-contact withdrawals; the post-withdrawal
  native suffix is not counted as ported.

Focused regressions: StockFloatWetStrollOwnerTest (414 exact turns,
3 successful dry-path refusals, 1 absent-holder refusal);
StockShallowLivingWaterTest (64 exact frames); ResidentCorpseWaterOwnerTest
(160 exact frames); StockFarmStaticShapeOwnerTest (9,710 exact frames).

At this pinned base two historical suites fail before the new behavior:
StockFloatGoalOwnerTest at world initialization (`world is not initialized`)
and StockActiveDryStrollOwnerTest on its first already-retired dry
constructor. Their baseline and candidate failures match; neither is
claimed green. The historical Float submerged-eye assertion is updated
to the now-supported positive bounded-air case.
