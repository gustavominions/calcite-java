# own-world level random source (CAL-3259, #1828)

The native dynamic Anvil `Network.publish_world` takes `dim.gen.seed`
for `world_seed` and initializes its random with
`level_random_seed(world_seed, dim.id)` from
`server/play.calx`. The private managed adopted Overworld now uses
that same own generator seed and exact dimension string via the
existing Stafford-13 / Java String hash implementation, rather than
`System.nanoTime()`. It continues to use the existing realm-local
clock, independent block-position stream and physical compound journal;
it does not seed the root level or override saved clocks.

`tools/reference/reproduce-managed-dimension-seed-spill.sh` extracts
the native seed, RNG and Containers spill algorithm from pinned Calx
`0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`. Its six vectors for
seeds 5/12/77 in `local:adopted` have SHA-256
`81e608463658b35e6f9ba89d9598f877ec0bb4657560b0550cda09ea5de1ecfc`.

`calcite.world.ManagedCampfireRuntimeTest seeds` runs three real adopted
Anvil worlds (5, 12, 5) with root seed77. Equal seed and dimension produce
equal raw physical position/motion; distinct seed produces distinct bits.
The first two cooked items survive the compound cut, and the next cooked
item after cold open reproduces its own level's native first draw,
as the native dynamic publication initializes that level source. Nine new
physical item rows (54 raw f64 values), actual own-seed command packets,
and independent persisted clocks are checked.

This is not positive natural spawning. The ordinary stock generated FULL
farm lane already takes the generator's seed; the private managed PREGEN
negative-only receipt still refuses positive initial farm draws, and the
adopted resident owner still refuses enabling spawning. Natural slime and
trial-spawner actor behavior and the live plugin world API remain outside
this scope.
