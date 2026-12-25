# Resident living climbable fall reset

The active, ordinary living resident movement owner now consumes the
climbable portion of Calx 0a957126's `world/mob.calx:
inside_walk_resolved`: for an admitted `Inside` with `center_inside`
whose block belongs to `#fall_damage_resetting`, reset the prior fall
before `Living.check_fall_dy` adds the current downward displacement.

The nine stock `#climbable` names were checked in the pinned 26.4.1
registry asset, as the nested climbable subset of
`#fall_damage_resetting`. This is deliberately not the web/berry
`makeStuck` behavior, the player portal/reset behavior, or an admission
of custom blocks. For these ordinary climbables the source's inside is
the whole candidate cell. The living-only reader uses the existing
axial visit order and budget, with the originally requested axes,
the actual feet position and float body dimensions. It remembers the
first candidate contact across legs, including a body contact whose
feet segment missed the cell. The actual source center check is the
feet-position segment, not the body's midpoint. Its initial point
uses both faces inclusive; the entering line is strict between endpoints
with the source's other-axis epsilon. The current tick's fall remains
subject to the existing fluid multiplier and landing path.

The separate nonliving stock owner continues its original fluid-only
fall path. Stationary NoAI/dead body paths, custom shape effects,
climbing locomotion, webs, berries, and full native inside/UNKNOWN
request ordering remain outside this slice.

## Validation

The source-derived test covers all nine tag names with center hit,
side-only miss, accumulated versus current fall, ground versus airborne,
and nonliving controls. Additional cases cover signed movement,
horizontal requested-vs-actual axis order, strict final face versus
inclusive initial face, first contact across multiple legs, negative
chunk coordinates, the shared 16-step budget with endpoint fallback
and refused unsupported effect categories.

Four actual saved Anvil falls run through LiveResidentMobs/LiveItemEntities
and the stock geometry: cow crossing a vine's center, side-only, dry,
and a loose item crossing the same vine. They flush and reopen in dry
terrain, preserving the exact pending fall before continuing the fall.
The old resident owner fails the center case (7.900000000000006 instead
of 0.4000000000000057).

The existing 256 resident motion order traces are unchanged; native-derived
water contact vectors, item/orb fall, corpse travel, farmland damage/trample,
growth room, zombie helmet, blaze water and live zombie target suites passed.
No new direct Calx executable comparison or speed result is claimed;
CAL-3242 remains partial.
