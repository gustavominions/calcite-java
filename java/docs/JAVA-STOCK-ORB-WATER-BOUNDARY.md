# ordinary XP orb water / air boundary

Pinned Calx `0a957126`, `ExperienceOrb.tick_start`,
`tick_rest`, `blocks_act`, `Body.update_fluids`, native
`land` and `fall_distance_multiplier`. The previously exact
ordinary seeded saved orb water owner required water at its feet
and positive water depth. It could not continue across a real
air boundary or admit a real dry neighbor before its first
water entry.

The same canonical previously admitted saved body now takes the
existing free-sweep fluid proof in an actual nearby ordinary
water/air shell in one held FULL column. The source's baseTick
water-depth and independent eye-height observation precede the
actual current and per-body eye buoyancy/gravity, movement and
f32 drag. Dry entry never gets a made-up water impulse; partial
water does not imply submerged eyes, and an actual dry exit
retains the native dry movement until later real re-entry.
A held section-fluid-count negative avoids an added scalar shell
walk for an ordinary dry orb with no water anywhere nearby.

Unlike the native ItemEntity and Living inside walkers, the
native ExperienceOrb `blocks_act` does not set
`touched_water`. Its fall multiplier therefore uses the water
state from the beginning of this actual entity turn. A real
dry-to-water crossing keeps the existing fall and this turn's
actual downward displacement, even though the swept body touches
water. The next wet baseTick resets that fall. A wet-to-dry
sweep still carries the wet zero-fall multiplier for its entire
current turn. The existing native ordinary unlit fire counter
normalizes to zero after inside, with no added sound, damage,
splash or body RNG draw.

The complete neutral shell, bounded velocity, same FULL
column, existing precise selected saved-constructor source,
unmounted ordinary unhurt body, real no-peer/no-player and
headless audience checks remain. The new owner requires actual
ordinary water in that shell at each cut; no unknown fluid,
bubble, collision, player following, merge, burning, damage,
receiver, spawn, entity, or ticket authority is inferred.
An initial genuinely dry orb retains its existing dry push
candidate; a positive wet turn retires it just as the earlier
water owner did. A real floor or other proof loss retires the
private boundary lane, not the underlying admitted orb.
The old item water and terminal lava-departure owners retain
their exact prior gates.

## native physical proof

`java/tools/reference/stock_orb_water_boundary_fixture.calx`
runs actual Calx `ExperienceOrb.loaded`, `tick_start`,
`tick_rest` and real stock fluid facts. The pinned native
compiler is `d41d6e119a66983359184bdde464281da7c4debb`,
release x86-64-v3. 192 source rows over six profiles and cold/
continuous constructor variants: downward dry entry, buoyant
ascent with air exit/re-entry, horizontal departure and
horizontal dry entry, flowing low water, and no-gravity ascent.

**148 exact accepted physical Java Anvil frames**, of which
64 see wet entry and 84 dry entry; 30 fully submerged-eye and
34 partial-water frames. Six entry transitions, eight exits,
two re-entries, six actual cold saved-body reopens and six
real neutral-floor proof withdrawals. After each floor boundary,
the existing generic admitted body still advances its age; those
unowned subsequent source rows are not counted as parity.
Every accepted raw feet/motion/fall word, source water/eyes
observations, age, health, Fire, Value, Count and exact private
seed compare against the real native executable. No new sound
or event is emitted. The actual first dry horizontal entry
retains native fall 4.25, whereas the legacy unseeded ordinary
owner still yields 0; that existing fallback is unchanged.

Reference TSV SHA-256
`87a26f0a291109a95a0591dcf409b2599bd41e17496ed32ae5e18c1a4e7ddbe8`.
To reproduce, copy the fixture to pinned native `src/test/`
under its name and build release x86-64-v3; emit stdout.
The actual `StockOrbWaterBoundaryOwnerTest` uses the selected
saved-constructor reservations, physical held terrain and actual
flush/reopen. This is parity for this local ordinary free
boundary owner, not whole-server or performance parity.
