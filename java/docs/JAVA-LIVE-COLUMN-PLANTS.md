# stock cactus and sugar-cane survival

Native source: `3184491e:src/world/random_ticks.calx` CAL-380
`grow_cactus` and `grow_cane`; `src/worldgen/survive.calx` cactus and sugar
cane support; `src/worldgen/shapes.calx` their one-tick survival schedule;
and `src/world/block_updates.calx` scheduled destruction.

The live random dispatcher retains the existing stock age edits but reads
the actual columns, refusing missing inputs instead of guessing air. The
cactus age-eight flower check now includes the native additional liquid
check above the would-be flower before the chance draw. The hidden age
edit still writes without client publication, and the new upper plant
publishes normally.

Shape updates schedule a one-tick recheck when a cactus or cane loses
support. The vanilla cactus sand tag, sugar-cane substrate tag, water
fluid and adjacent frosted-ice tag are expanded from pinned 26.4.1 assets.
The scheduled callback checks the actual current state and supports again.
Only a still-invalid plant enters the existing ordinary natural loot
reservation and block-drops gate; a completed removal publishes its actual
stock level event 2001. Native game-event dispatch is not claimed, and
the visual break cannot precede a refused durable edit.

The physical real OnlineWorldFactory fixture checks the native cactus
draw threshold and blocked-liquid no-draw, hidden vs visible age updates,
frosted ice and waterlogged soil adjacency, delayed support recheck,
actual cane/cactus drops and suppressed drops, and terrain/entity Anvil
reopens. Custom support blocks and plugin guards remain outside scope.
