# ordinary young chicken dry flight

Pinned Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, actual
`Mob.loaded`, `Entities.tick_next`, `Mob.follow_parent_goal`,
`Navigation.create_path`/`create_paths` and `Mob.chicken_step`.
Young chickens previously lost the native movement stream on an
initial dry airborne saved body. The existing ordinary chicken
flight owner now retains its actual young-body voice, movement
emissions and late wing/fall clocks through landing and subsequent
neutral grounded travel. Baby ambient/step identities and the 1.5f
ambient pitch base match native; natural young age advances but the
egg clock stays frozen. The previously proved grounded constructor
still selects the original grounded FollowParent owner.

The actual no-flags FollowParent selector uses the existing held
kin index, parent clock, last-tie semantics and 5-full-pass request
lifetime. A lone young body or a closed same-column cohort with
up to two already-admitted still adult kin is eligible, with the
existing current peer/terrain swept guard. A due request normalizes
the actual adult's target before native dry airborne canUpdatePath
rejects it; no path or authority is manufactured. After landing the
actual current neutral grounded path proceeds at source modifier
1.1, preserving the order of lower Stroll START then parent TICK.
The young route deliberately refuses its age-zero size transition,
terrain-changing path dispatch, active peers, player audiences,
unknown holders, non-neutral terrain or wet/damaged bodies.

Native fixture: `java/tools/reference/stock_young_chicken_travel_fixture.calx`,
compiled with pinned compiler `ff3db0faa92327a95489169732761d34c24ce9a7`
using `calx build --stdin src/test/stock_young_chicken_travel_fixture.calx`
from the exact source checkout. It invokes the actual entity/body/goal
owners over a neutral grass fixture, not a full server. Native output
607 rows across seven trajectories (318 airborne, 289 grounded,
107 selected-parent turns; 24 FLAP, 6 STEP and 5 HIT_GROUND posts,
6 baby step and 5 baby ambient sounds). TSV SHA-256:
`a5ff42a4891900a551dd806f4a1d925c886aabe2a13c68af4626171b9f915351`.

`StockYoungChickenTravelOwnerTest` runs both existing constructor
streams against physically held neutral terrain and actual entity
Anvil. All **1,214** frames match raw feet/velocity/fall, yaw/pitch/
head, ground, body RNG, no-action, Stroll, actual parent requests
and nav cursor, wing clocks, movement events and sounds, native
age/egg state, and still-kin saves. No new holder. Fourteen final
cold reopens and two real mid-flight cold reopens retain saved
bodies; two active young peers withdraw without invented events,
and a saved immediate age-zero transition is refused before
exact-flight admission. The previous code loses the native receipt
on the very first flight turn. Existing adult Chicken (1,200 frames),
grounded young FollowParent (2,192 frames) and lamb growth (640
frames) regressions pass. No whole native #1785, dynamic terrain,
new species, new authority or performance claim.
