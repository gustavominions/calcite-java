# Stock level random initialization (D311)

The native stock level is created with a fresh initial seed. In
`server/network.calx`, setting the level's `TapedRandom.new(seed)` does not
draw any bits, and the independent `BlockRandom.value` starts at the
seed's wrapped low 32 bits. The ordinary startup draws eight independent
entropy bytes per dimension through the native link. The optional
`level_random_seed(base,id)` is Stafford13 of the base XOR the signed
Java string hash of the full dimension name, not the world-generation seed.

The live Java `OnlineWorldFactory` now creates one owner-confined
`StockLevelRandom` per realm from fresh independent eight-byte seeds and
shares it with the existing level weather, simulation, fluid/block,
command-loot and plugin sound paths. The simulation initializes its
separate position generator from the initializer's low 32 bits without
advancing the shared level stream. A read-only Legacy.State may be captured
by the owner but the RNG rejects draws from foreign threads. Explicit
injection of another RandomGenerator into the existing simulation bind
method still reserves a draw for the position generator, as older detached
tests expect. The factory's explicit test seed supplier is not a user-facing
seed setting; normal startup does not use the world's seed.

## Actual native receipt

Native source `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, compiler pin
`ff3db0faa`, native `server.play.level_random_seed`, `random.taped.TapedRandom`
and actual `world.weather.advance`. Four bases (1103, 0, -1, negative long)
and four named dimensions (including an independent custom name) are checked.
For each of 16 seeds, 32 mixed draws include bound 168001, bound 1073741825
(rejection sampling), power-of-two bound 64, signed int/long, Boolean, raw
float, raw double, raw Gaussian including cached second samples, and raw
48-bit state. All 529 rows (63,598 UTF-8 bytes) match exactly:
`3825989d0649a37a2d8b5e094f9fb5e6cb738ecbabdab80292f3c0bbea079db9`.

The first Overworld tick with explicit base 1103 draws thunder time 48043
and rain time 120668; raw level state afterwards is 46278740454505.
`StockLevelRandomOwnerTest` checks the native digest by default and
`--witness` emits the comparison stream. The native source witness is
`java/tools/native-witnesses/level_random_init_witness.calx`; build at the
pinned revision by placing it in native `src/rig/` and invoking
`calx build --release`.

With `CALCITE_TEST_PLAY_ASSETS` pointing at the verified stock assets, the
same Java test opens a disposable physical flat world through the actual
factory, initializes all three dimension owners with injected native seeds,
checks that command and live fluid/simulation owners use that exact RNG
object and position initialization did not consume a draw, executes the
real first weather tick with random block ticks disabled, compares
subsequent command/sound/loot draws and the untouched other-dimension
streams, then closes/reopens physical saved world data and checks the exact
weather timers. The foreign-thread rejection also preserves raw state.

Scope: actual shared owner stream startup and scalar RNG receipt, not a
recorded entropy/tape or hot-reload protocol, native entity constructor
seed binding, shared spawn RNG phase/order, full weather or region dispatch.
Natural spawning still has its separate legacy owner-path gaps; binding it
before correcting candidate ordering/phase semantics would shift the real
level's RNG. No parallel setting, replay acceptance or performance claim
changes here.
