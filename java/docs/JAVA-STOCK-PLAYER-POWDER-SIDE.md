# ordinary player powder snow with feet outside

Calx `0a957126`, compiler `d41d6e11`. The existing quiet ordinary player
inside/thaw owner now accepts real powder-snow contact at a player's side
or torso, while their current feet are air. This is the native
`player_powder_snow` return before stuck motion, fall reset, impulse reset and
particle draws. Actual air/plain-powder only, ordinary one accepted axial
leg or still pose, no active effects or custom speed base/modifier, no
burning after the base fire tick, and no mixed water/powder contact.

The native inside geometry uses the powder-specific .9f shape where fall
distance is greater than 2.5. The Collector contributes FREEZE once for
each contacting step, not once per cell. The callback's actual foot-block
read follows the entire ordered inside walk, then EXTINGUISH has nothing
to burn or melt. `Living.freeze` and `ai_end` retain the increment where a
stock player can freeze; the stock leather freeze-immune armor slots leave
the player thawing by two. A missed shape also thaws. Fall distance is
unchanged, because the feet did not enter powder snow.

The real level game rule `freeze_damage` gates the fully frozen cap:
the complete 140-tick cap is admitted when that rule spares freeze damage.
The damage-enabled positive cap and feet-inside motion/snowflake path
remain outside this owner. At the stable cap native Attributes.replace
still writes its unchanged transient speed modifier; the relevant revision
is carried through existing self and authorized peer tracking without
re-pairing or changing recipients.

The native fixture calls original `inside_told`, `Living.touch`, Collector,
`freeze/after_inside/ai_end`, DamageRules.spare, ChunkReads, dirty entity
data and attribute writers. Exact 422 source rows and physical Java player
file reopens, including dry torso and side contact, the special missed
fall shape, signed chunk borders, forward and reverse multistep moves,
leather boots, full cap and cold resumption. SHA-256
`bdb33b5eaf8e098a2da351c0e8bc52a16aa90694d65d83971a22bdf079d8c448`.
Both self and already-paired observer dirty packet bodies compare exactly,
including the repeated cap's attribute-only updates. The actual terrain
is physically held and unchanged. No new permission, damage, RNG, custom
registry or whole-server parity claim.
