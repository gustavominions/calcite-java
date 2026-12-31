# ordinary player thaw and temporary movement penalty

Calx `0a957126` (`Network.player_inside/player_freezing`, `Living.ai_end`, compiler
`d41d6e11`). The existing ordinary held-air/plain-water phase also admits saved
frozen ticks 1..140 with the default walk-speed base, no attached speed
modifier and no active effects. There is no powder-snow contact in this phase.
Native `after_inside` runs first, leaving Fire=-20 without a thawing hiss.
Then `ai_end` decreases freezing by two, saturating at zero. Its
`minecraft:powder_snow` ADD_VALUE modifier uses the native f32
`-.05F * (frozen / 140F)`, widened to double; the stock movement base is
`(double).1F`. The modifier is transient, never serialized into player NBT.
At zero it is removed; metadata field 7 precedes the attribute packet.
The peer presentation retains the existing authorized pairing path, with
an exact frozen-only dirty metadata update followed by the current speed
attribute. The existing attack speed-distance calculation consumes this
temporary movement penalty.

The source fixture `stock_quiet_player_thaw.calx` executes original
`Living.player_body/after_inside/ai_end`, `ChunkReads`, dirty
entity-data and attribute wire serializers. 888 complete TSV rows, covering
all 140 initial counts in dry and rainy ordinary movement, full warm/cold
thaw routes and both the introduction and removal of the penalty. Java
reopens actual held Anvil and actual player files, then resumes physical
saves at the cold cuts. SHA-256
`ea24641902789a0551f39ba8c26f933cb927c7b94acfbb7910a5125d8d1d0890`.

Powder-snow movement, equipment/effect-driven freezing, freezing damage,
custom movement attributes and any sound path requiring native player
RNG are still outside this owner. No admission or authentication change,
nor complete player/server parity is claimed.
