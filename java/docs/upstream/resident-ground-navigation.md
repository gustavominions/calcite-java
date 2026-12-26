# Ordinary stock ground target requests

Pin: Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`.

Native `world/navigation.calx` GroundPathNavigation.create_path first asks
`now_at` at the target column's minimum y, projects to the surface, then
`create_paths` refuses a dry airborne or below-minimum owner and reuses its
unfinished path for the same projected block. The surface is based on
legacy **isSolid** and **isAir**, not full collision or fluid occupancy.
For air, the descent stops at any non-air; if none is below, the ascent
finds the first non-air and continues out of solid. The native
`world/mob.calx` ordinary TemptGoal calls moveTo(entity) on each full goal
tick unless distance squared is strictly below 2.5 squared; BreedGoal
calls it on each full goal tick.

The Java live stock physics owner now projects the target inside an actual
current FULL holder without requesting an absent or retained stale body. It
uses the exact pinned stock AIR and SOLID bits for all 37,840 states,
including non-solid/non-air. The Java full-goal owner consults the projection
for each ordinary dry Tempt/Breed request; a dry airborne or unavailable
target cannot create a route, an unfinished same projected target reuses
the currently owned entity-request route, and changed targets or exhausted
routes reach the existing search immediately instead of the previous
eleven-call search throttle. The strict close-range Tempt stop remains
unchanged. Detached/custom adapters and unsupported wet-body movement use
the previous lane. Unproved state IDs, extreme heights or absent current
FULL holders yield no projected target.

The stock mask source is `block_facts.calx` sha256
`9fe92b9319be1c30b3ab9f1ac1570c4397e1d607a7aa2df4004f2e679671de43`,
`block_flags.calx` sha256
`ee1ab31b0976b0de3787bfffa3b684f445fd5cd9518dd3f3ab3a69af8a8b009f`.
The decoded 37,840-byte mask has SHA256
`29010bc7b656b0d203c90f6bc79de041e456a18064167c6223245faa908fa665`.
Regenerate it with
`python3 java/tools/reference/extract-resident-ground-navigation-facts.py <pinned checkout> java/src/main/resources/calcite/world/resident-ground-navigation-26.4.1.b64`.
The native fixture directly extracts surface_of, can_update, is_done,
the create_paths refusal/reuse prefix, goals_start_at and the strict
Tempt stop predicate, with classified stock cells and explicit native
search-result receipts. It does not run the full native pathfinder.
See `java/tools/reference/reproduce-resident-ground-navigation.sh`.

ResidentGroundNavigationTest compares 30 native surface coordinates
against real held stock blocks (stone, water, cave/void air, dimension
ceiling), with additionally absent-holder and extreme-height refusals.
It compares 60 actual ordinary goal ticks with real held shape queries:
an enclosed adult's exhausted route consults terrain on each due tick,
the open floor retains an unfinished same normalized target even when
the player's height changes, requests a changed x block immediately,
stops nearby, refuses the missing neighbor without creating it, and
keeps the previous route when the target returns. An airborne body
requests but never searches; the enclosed breeding pair requests every
full tick. Four actual Anvil reopens confirm transient route state is
not stored. The pre-port baseline fails the closed-room search at tick 3.
The prior suite LiveNavigationSearchTest still reproduces its 62 held
route digest and byte order without modification.

Not claimed: complete native Navigation (node evaluator, region
open/request order, path identity/trim/recompute, every-turn move control,
exact failed-search behavior outside this witnessed request cut),
fluid/rider or custom path type handling, full movement/AI behavior,
whole-server parity or new record/replay capabilities. No new command,
permission, species, or network authority.
