# Native ambient draw on a witnessed ordinary idle body (#1739)

Calx `0a95712650ed9b8ec7f19a9a04e0933de1d8fdc0`, source:

* `world/mob.calx::base_tick_end` draws the living mob's own
  `next_int_below(1000)` on every alive body turn, tests it against
  the transient ambient timer, and increments that timer. On a
  due turn it resets to `-ambient_wait()` and calls the ambient
  sound path, after baseTick and before AI. Native `test/mob.calx::lit`
  explicitly checks the ambient draw before a zombie's later
  burn draw.
* Ordinary monster interval 80 and hostile source; ordinary
  animal interval 120, neutral source; cow/mooshroom volume
  0.4, other admitted adults volume 1. The native mooshroom
  falls back to the cow sound set. The cow classic/moody,
  pig classic/big/mini, chicken classic/picky adult ambient names
  come from the pinned stock bundle's animal sound-variant
  JSON. Sheep, zombie and blaze have their static native names.
* `voice_pitch` reads two body floats, computes (a-b)*0.2f+1f
  for the adult. `world/living.calx::play` suppresses the output
  for Silent, **after** the due voice pitch was read. Its ordinary
  sound path is positional, not an entity tracker event.
  `server/level.calx::play_sound_from_source` advances that level's
  independent Stafford sound seed, with range 16 for these volumes.

The existing Java stock resident owner did not draw this ambient
stream. This patch introduces an explicit **body-seeded** idle
lane. Both body seeds and the ambient output sink must be bound;
the default live body-seed wiring is still disabled. The
level-bound sink uses the existing stock shared per-level sound
sequence and positional publication path, not the separate legacy
resident sound entropy and not a per-viewer draw.

The witnessed stock body is a healthy unmodified NoAI adult,
NoGravity, stationary, dry and isolated on the current held
stock shell, with no equipment, effects, hurt/attacker/impulse,
rider/unknown body projection, pending fall/sticky input or
animal growth/egg transition. A zombie's burn rule must be off
in this lane. Unknown sound variant spellings are refused rather
than assumed. The lane cannot restart after any unsupported
active turn or an accepted hurt because the native body clock,
hurt reset and previous draws are then not established. This
does not implement the missing ambient/AI/sound order of the
general body, active or unseeded resident. The natural and
replay owner epochs are not changed. There is no new persistent
timer or RNG field.

## Native independent focused witness

Run

```sh
bash java/tools/reference/reproduce-resident-idle-ambient.sh <upstream checkout> <pinned calx binary>
```

The small native fixture extracts the original `base_tick_end`
ambient block, `ambient_wait`, `voice_pitch`, static
`play_ambient_in` tail, `Living.play`, and constructor UUID
and Stafford mix expressions from the pinned source, with the
real native LegacyRandom and ordinary static adult sound facts.
It is an extracted source/RNG/positional sound record witness,
not a full native Mob tick, world or native packet serializer.
4800 rows across 12 configurations (all supported adult stock
species, all pinned ordinary adult farm variants, and Silent
blaze) are retained as `resident-idle-ambient-0a957126.tsv`.
SHA-256: `3ded757ea04e69ad003a7680abc02c929d7ca378852ec2f034dd241fbc6900b8`.
Every row contains the terminal raw body seed; emitted rows also
contain exact sound name, source, f32 volume/pitch bits and
independent sound seed.

`ResidentIdleAmbientTest` runs the existing actual FULL held
stock geometry and entity owner with explicit body seed binding
and the ordinary level sound publication sink. The 4800
per-turn body states match the native fixture; 33 actual
positional sound publications match the fixture's source/sound,
f32 bits and seed, plus registered pinned sound IDs, position,
radius, wire round trip, and near/far audience isolation.
Twelve physical Anvil flush/reopens verify the transient clock
restarts with its newly admitted body stream (another 240
turns), while saved chicken timers remain native-shaped and no
ambient timer is written. Another 600 turns verify that
unbound sink, unseeded body and initial unsupported nonzero
motion do not enter this lane. The old independent test probe
differs on the first actual ambient draw, before a sound is due.

Eight earlier constructor/body, idle/despawn, helmet/sunburn,
enemy/presence and search/player-turn suites pass unchanged with
assertions enabled. No existing golden is rewritten. The
explicit source-backed scope is not a claim of default live
ambient playback, native global sound ordering, body seed
admission completeness, or server performance parity.
