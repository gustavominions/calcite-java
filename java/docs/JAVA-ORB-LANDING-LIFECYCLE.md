# Resident experience-orb landing state

Source Calx 0a957126: CAL-3046 (#1785), `world/experience_orb.calx`
(`tick_rest`, `blocks_act`) and `world/body.calx` (`land`,
`fall_check`), with the level random owned by `world/entities.calx`.
The orb's normal owner now preserves and updates the Double NBT
`fall_distance` field. After the ordinary accepted move and the
existing block-effect hook, before friction and the separate orb
vertical bounce, it calculates the fall from exact rounded positions
and the original requested move's axis order. The standing stock
fluid-contact rules are used; a completed positive fall resets once.
If that orb's support block is farmland, the existing dimension's
owner float is consumed once (without trampling). The narrow loose-item
body is not reused for orb support. Where that support is a stock honey
block, the owner's existing ambient honey-slide publication sends
the same sound as an item (unless Silent). The one-shot entity event
54 is observed only by already-paired viewers, using the current
resident's event counter; neither a new pair nor an Anvil reload
replays it.

This is an incremental source-port patch after the dropped-item
CAL-3046 landing change. It does not alter any authentication,
merge, pickup, friction, bounce, or Java air-only prepared
orb behavior. The existing live orb tracker gains landing presentation
without changes to its ordinary position or velocity packets. The ground/water checks here use the existing
stock resident movement/fluids. Piston/lid displacement history,
other entity-inside effects, honey via displaced dynamic block shapes,
and full `HIT_GROUND` game-event dispatch remain outside the supported slice.

`ResidentWaterFallTest` now includes 20 actual XP-orb landings with
all farmland moisture states, a save/reopen during the fall followed
by exact accumulated Double distance, water resetting a positive
saved distance, zero distance not drawing, ordinary stone controls,
and no duplicate draw across further movement/reopen. The owner's
seeded stream's subsequent word and unchanged support block are
verified. Prior 22 directed item cases, eight item reopen cases and
the existing swept-water vectors remain exercised.

Four further honey cases validate exact ambient slide sound bytes and
entity-event 54, including silent (event only), water and zero fall
(neither), no duplicate peek, no history for a later viewer and no
replay after physical unload and re-admission.
