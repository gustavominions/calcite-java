# quiet player water inside

This extends the existing stock quiet player rain owner, not the fluid base-tick
or transport authority. Calx `0a957126`, compiler `d41d6e11`: ordinary loaded
survival/adventure bodies with one accepted axial movement or stationary,
standard size, no burn remaining after the native base fire tick, no freezing.
Only real held all-air/plain-water cells are admitted. Waterlogged blocks,
bubbles, lava, other block effects and unavailable columns keep the old path.

Native `inside_told` reads the block above every fluid candidate for
`FluidState.getHeight`, even after an earlier wet contact. The one-cell fluid
AABB uses the original un-deflated body and exact f32 fluid height. Plain water
contributes only EXTINGUISH. In this quiet branch `after_inside` sets Fire=-20
and consumes no RNG. The actual water contact (not just a water block in the
box) survives as `touched_water` through the following accepted move until the
next base fluid sample clears it. Thus a dry-ended horizontal crossing still
cancels the following fall. A missed fluid shape does not.

`stock_quiet_player_water.calx` exercises the native `inside_told`, `Collector`,
`fluid_effects`, `Body.fire_tick/in_rain/after_inside`, `ChunkReads` and
`Body.accumulate_fall` on 512 cases. The matching Java physical terrain test
edits/reopens Anvil, makes real accepted player moves, reopens 512 real player
saves, compares complete TSV rows, and checks UNKNOWN ticket issuance/expiry.
The result includes 176 wet-latched and 80 missed-shape dry descents.
Witness SHA-256 `bc570a179e580b3ae837d99b06f90de4389a12fccaf881d6e24219595331b3f6`.
The fixture uses clear weather; the previous rain/BIOMES owner is unchanged.

No new asynchronous holder, sound or RNG path, effect-derived movement authority,
plugin/waterlogged admission, or whole-server parity claim.
