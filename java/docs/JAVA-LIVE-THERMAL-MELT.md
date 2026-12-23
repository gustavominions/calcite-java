# stock random ice and snow melt

Native reference: `3184491e:src/world/random_ticks.calx`, ICE and
SNOW_LAYER dispatch and `melt_ice`. Ordinary ice melts when its block
light exceeds 11 minus its state dampening, and snow layers when block
light exceeds 11. The sky light is not part of these thresholds.

The production dimension owner explicitly supplies the stock
`gameplay/water_evaporates` attribute: only the Nether type declares it
true in the pinned 26.4.1 dimension, biome and timeline data. Accepted
ordinary ice replacements become source water except there, where they
become air; water enters the existing liquid placement/notification path.
Snow uses the same ordinary loot reservation and block-drops gate as
natural leaf decay. Its stock loot requires an entity, so natural snow
does not manufacture snowballs. Scheduled frosted/brittle ice and non-stock
attributes are not included.

The real OnlineWorldFactory fixture uses actual glowstone and propagated
block light at both exact thresholds and one level above, in Overworld,
Nether and End, checks no item or random draw is invented, and verifies
Anvil reopens. Native `block_destroy` game event dispatch remains pending:
there is no connected matching game-event consumer in this owner yet.
No substitute packet, sound, or speculative event bus is introduced.
